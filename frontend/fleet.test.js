import test from "node:test";
import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import { JSDOM, VirtualConsole } from "jsdom";

const staticDir = new URL("../backend/src/main/resources/static/", import.meta.url);
const html = await readFile(new URL("fleet.html", staticDir), "utf8");
const apiScript = await readFile(new URL("js/api.js", staticDir), "utf8");
const flush = () => new Promise((resolve) => setImmediate(resolve));
const response = (status, body) => ({ status, ok: status >= 200 && status < 300, json: async () => body });

const hub = (identifier, changes = {}) => ({
  identifier, name: `Hub ${identifier}`, latitude: 40.64, longitude: -8.65, capacity: 4,
  active: true, occupied: 1, freeSlots: 3, eligibleBicycles: 1, ...changes,
});
const bike = (fleetId, changes = {}) => ({
  fleetId, hubIdentifier: "forum", status: "DISPONIVEL", batteryPercent: 80, eligibleForBooking: true, ...changes,
});

let sequence = 0;
const openWindows = [];
test.afterEach(() => { while (openWindows.length) openWindows.pop().close(); });

/** Abre a página com a frota dada. `fleet` pode mudar a meio do teste, como se outra pessoa a alterasse. */
async function setup({ role = "ADMIN", loggedIn = true, hubs = [hub("forum"), hub("estacao")],
  bikes = [bike("bike-1")], write = () => response(200, {}) } = {}) {
  // O jsdom não navega: cada redirecionamento chega aqui como "not implemented"
  const redirects = [];
  const virtualConsole = new VirtualConsole();
  virtualConsole.on("jsdomError", (error) => redirects.push(error.message));
  const { window } = new JSDOM(html, {
    url: "http://localhost:8080/fleet.html", runScripts: "outside-only", virtualConsole,
  });
  openWindows.push(window);
  if (loggedIn)
    window.sessionStorage.setItem("mober-session",
      JSON.stringify({ token: "test-token", user: { id: 9, name: "Helena", role } }));

  const fleet = { hubs, bikes };
  const calls = [];
  window.fetch = async (url, options = {}) => {
    const call = { method: options.method || "GET", url: String(url), body: options.body && JSON.parse(options.body) };
    calls.push(call);
    if (call.method !== "GET") return write(call);
    return response(200, call.url === "/api/hubs" ? fleet.hubs : fleet.bikes);
  };
  globalThis.Mober = window.eval(`${apiScript};Mober`);
  globalThis.window = window;
  globalThis.document = window.document;
  await import(new URL(`js/fleet.js?test=${sequence++}`, staticDir));
  await flush();

  const $ = (id) => window.document.getElementById(id);
  const rows = (body) => [...$(body).querySelectorAll("tr")].map((row) => row.textContent);
  const type = (id, value, event = "input") => {
    $(id).value = value;
    $(id).dispatchEvent(new window.Event(event, { bubbles: true }));
  };
  const writes = () => calls.filter((call) => call.method !== "GET");
  return { window, $, rows, type, fleet, calls, writes, redirects };
}

// ---------- Acesso e listas ----------

test("o administrador e o operador abrem a página pela entrada Frota do menu", async () => {
  for (const role of ["ADMIN", "OPERATOR"]) {
    const { $, redirects } = await setup({ role });
    const link = $("topbar").querySelector('nav a[href="fleet.html"]');

    assert.deepEqual(redirects, [], role);
    assert.equal(link.textContent, "Frota");
    assert.equal(link.getAttribute("aria-current"), "page");
  }
});

test("o estafeta e quem não tem sessão são redirecionados sem pedir dados da frota", async () => {
  for (const options of [{ role: "COURIER" }, { loggedIn: false }]) {
    const { $, redirects, calls } = await setup(options);

    assert.equal(redirects.length, 1, JSON.stringify(options));
    assert.match(redirects[0], /navigation/i);
    assert.equal(calls.length, 0);
    assert.equal($("topbar").querySelector('a[href="fleet.html"]'), null);
  }
});

test("mostra os hubs com a ocupação e as bicicletas com o hub, o estado e a bateria", async () => {
  const { $, rows } = await setup({
    hubs: [hub("forum", { name: "Fórum", capacity: 5, occupied: 2, freeSlots: 3 }),
      hub("velho", { name: "Antigo", active: false })],
    bikes: [bike("bike-2", { hubIdentifier: null, status: "MANUTENCAO", batteryPercent: null, eligibleForBooking: false }),
      bike("bike-1", { batteryPercent: 72.5, eligibleForBooking: false })],
  });

  const [old, forum] = rows("hubs-body"); // por nome
  assert.match(old, /Antigo.*Inativo/);
  assert.match(forum, /Fórum.*forum.*Ativo.*2 \/ 5/);
  const [first, second] = rows("bikes-body"); // por identificador, seja qual for a ordem do servidor
  assert.match(first, /bike-1.*Fórum.*Disponível.*72,5 %.*Não/);
  assert.match(second, /bike-2.*Fora de um hub.*Em manutenção.*Desconhecida/);
  assert.equal($("count").textContent, "2");
});

test("pesquisa por identificador e filtra por estado e por hub", async () => {
  const { $, rows, type } = await setup({
    bikes: [bike("mober-1"), bike("mober-2", { hubIdentifier: "estacao" }),
      bike("outra-3", { hubIdentifier: null, status: "MANUTENCAO" })],
  });

  type("f-text", "MOBER");
  assert.equal(rows("bikes-body").length, 2);
  type("f-hub", "estacao", "change");
  assert.equal(rows("bikes-body").length, 1);
  assert.match(rows("bikes-body")[0], /mober-2/);
  type("f-text", "");
  type("f-hub", "", "change");
  type("f-status", "MANUTENCAO", "change");
  assert.equal(rows("bikes-body").length, 1);
  assert.match(rows("bikes-body")[0], /outra-3/);
  type("f-status", "EM_USO", "change");
  assert.match(rows("bikes-body")[0], /Nenhuma bicicleta encontrada/);
  assert.equal($("count").textContent, "0");
});

// ---------- Registar hubs e bicicletas ----------

test("o administrador regista um hub e vê-o logo na lista", async () => {
  const created = hub("novo", { name: "Novo" });
  const { $, rows, type, fleet, writes } = await setup({
    write: () => { fleet.hubs = [...fleet.hubs, created]; return response(201, created); },
  });
  type("hub-identifier", "novo");
  type("hub-name", "Novo");
  type("hub-latitude", "40.6412");
  type("hub-longitude", "-8.6501");
  type("hub-capacity", "3");
  $("hub-submit").click();
  await flush();

  assert.deepEqual(writes(), [{ method: "POST", url: "/api/hubs",
    body: { identifier: "novo", name: "Novo", latitude: 40.6412, longitude: -8.6501, capacity: 3 } }]);
  assert.match($("hub-msg").textContent, /Hub Novo registado/);
  assert.match($("hub-msg").className, /\bok\b/);
  assert.equal(rows("hubs-body").length, 3);
  assert.equal($("hub-identifier").value, "");
  // Já pode receber bicicletas, sem recarregar a página
  assert.ok([...$("bike-hub").options].some((item) => item.value === "novo"));
});

test("o administrador regista uma bicicleta num hub e vê-a logo na lista", async () => {
  const { $, rows, type, fleet, writes } = await setup({
    write: () => { fleet.bikes = [...fleet.bikes, bike("bike-2")]; return response(201, bike("bike-2")); },
  });
  type("bike-identifier", "bike-2");
  type("bike-hub", "forum", "change");
  $("bike-submit").click();
  await flush();

  assert.deepEqual(writes(), [{ method: "POST", url: "/api/bicycles",
    body: { fleetId: "bike-2", hubIdentifier: "forum" } }]);
  assert.match($("bike-msg").textContent, /Bicicleta bike-2 registada/);
  assert.equal(rows("bikes-body").length, 2);
  assert.equal($("bike-identifier").value, "");
});

test("só o administrador vê os formulários de registo", async () => {
  for (const [role, hidden] of [["ADMIN", false], ["OPERATOR", true]]) {
    const { $ } = await setup({ role });
    assert.equal($("bike-card").hidden, hidden, role);
    assert.equal($("hub-card").hidden, hidden, role);
  }
});

// ---------- Gerir uma bicicleta ----------

/** As ações do painel que estão visíveis, pelo identificador do seu bloco. */
const ACTIONS = ["move-form", "battery-form", "activate-form", "deactivate-box", "retire-box"];
const visibleActions = ($) => ACTIONS.filter((id) => !$(id).hidden);
const manageButton = ($, fleetId) => $("bikes-body").querySelector(`button[aria-label="Gerir bicicleta ${fleetId}"]`);

test("cada perfil só vê as ações que a API lhe permite no estado da bicicleta", async () => {
  const expected = {
    ADMIN: { DISPONIVEL: ["move-form", "battery-form", "deactivate-box", "retire-box"],
      MANUTENCAO: ["activate-form", "retire-box"] },
    OPERATOR: { DISPONIVEL: ["move-form", "battery-form"] },
  };
  for (const role of ["ADMIN", "OPERATOR"])
    for (const status of ["DISPONIVEL", "RESERVADA", "EM_USO", "SUSPEITA_AVARIA", "MANUTENCAO", "RETIRADA"]) {
      const { $ } = await setup({ role, bikes: [bike("bike-1", { status })] });
      const button = manageButton($, "bike-1");
      const actions = expected[role][status];

      assert.equal(Boolean(button), Boolean(actions), `${role} ${status}`);
      if (!actions) continue;
      assert.equal($("manage-card").hidden, true);
      button.click();
      assert.equal($("manage-card").hidden, false);
      assert.match($("manage-title").textContent, /bike-1/);
      assert.deepEqual(visibleActions($), actions, `${role} ${status}`);
    }
});

/** Faz uma ação no painel da bicicleta e devolve o que a página enviou e mostrou. */
async function manage(status, act, changed) {
  const page = await setup({
    bikes: [bike("bike-1", { status, hubIdentifier: status === "DISPONIVEL" ? "forum" : null })],
    write: () => { page.fleet.bikes = [bike("bike-1", changed)]; return response(200, page.fleet.bikes[0]); },
  });
  manageButton(page.$, "bike-1").click();
  act(page);
  await flush();
  assert.equal(page.$("manage-card").hidden, true);
  assert.match(page.$("bikes-msg").className, /\bok\b/);
  return page;
}

test("desativar põe a bicicleta em manutenção", async () => {
  const { $, rows, writes } = await manage("DISPONIVEL", ({ $ }) => $("deactivate-btn").click(),
    { status: "MANUTENCAO", hubIdentifier: null });

  assert.deepEqual(writes(), [{ method: "PATCH", url: "/api/bicycles/bike-1/status", body: { status: "MANUTENCAO" } }]);
  assert.match($("bikes-msg").textContent, /bike-1 desativada/);
  assert.match(rows("bikes-body")[0], /Fora de um hub.*Em manutenção/);
});

test("ativar envia o hub escolhido", async () => {
  const { $, writes } = await manage("MANUTENCAO", ({ $, type }) => {
    type("activate-hub", "estacao", "change");
    $("activate-submit").click();
  }, { hubIdentifier: "estacao" });

  assert.deepEqual(writes(), [{ method: "PATCH", url: "/api/bicycles/bike-1/status",
    body: { status: "DISPONIVEL", hubIdentifier: "estacao" } }]);
  assert.match($("bikes-msg").textContent, /bike-1 ativada/);
});

test("retirar pede confirmação e só depois envia", async () => {
  const { $, writes } = await manage("MANUTENCAO", ({ $, writes }) => {
    $("retire-btn").click();
    assert.equal(writes().length, 0);
    assert.match($("retire-confirm").textContent, /definitiva/);
    $("retire-yes").click();
  }, { status: "RETIRADA", hubIdentifier: null });

  assert.deepEqual(writes(), [{ method: "PATCH", url: "/api/bicycles/bike-1/status", body: { status: "RETIRADA" } }]);
  assert.match($("bikes-msg").textContent, /bike-1 retirada/);
});

test("mover envia o hub que a página mostrava como origem e o destino escolhido", async () => {
  const { $, rows, writes } = await manage("DISPONIVEL", ({ $, type }) => {
    type("move-hub", "estacao", "change");
    $("move-submit").click();
  }, { hubIdentifier: "estacao" });

  assert.deepEqual(writes(), [{ method: "PATCH", url: "/api/bicycles/bike-1/hub",
    body: { fromHubIdentifier: "forum", toHubIdentifier: "estacao" } }]);
  assert.match($("bikes-msg").textContent, /bike-1 movida para Hub estacao/);
  assert.match(rows("bikes-body")[0], /Hub estacao/);
});

test("registar a bateria envia a percentagem escrita", async () => {
  const { $, rows, writes } = await manage("DISPONIVEL", ({ $, type }) => {
    type("battery-percent", "95");
    $("battery-submit").click();
  }, { batteryPercent: 95 });

  assert.deepEqual(writes(), [{ method: "PATCH", url: "/api/bicycles/bike-1/battery", body: { batteryPercent: 95 } }]);
  assert.match($("bikes-msg").textContent, /bike-1 com a bateria a 95 %/);
  assert.match(rows("bikes-body")[0], /95 %/);
});
