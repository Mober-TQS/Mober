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
const review = (requestId, fleetId, changes = {}) => ({
  requestId, bicycleFleetId: fleetId, hub: { identifier: "forum", name: "Fórum" }, createdAt: "2026-12-10T10:00:00Z",
  ...changes,
});
const bike = (fleetId, changes = {}) => ({
  fleetId, hubIdentifier: "forum", status: "DISPONIVEL", batteryPercent: 80, eligibleForBooking: true, ...changes,
});

let sequence = 0;
const openWindows = [];
test.afterEach(() => { while (openWindows.length) openWindows.pop().close(); });

/** Abre a página com a frota dada. `fleet` pode mudar a meio do teste, como se outra pessoa a alterasse. */
async function setup({ role = "ADMIN", loggedIn = true, hubs = [hub("forum"), hub("estacao")],
  bikes = [bike("bike-1")], reviews = [], write = () => response(200, {}) } = {}) {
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

  const fleet = { hubs, bikes, reviews };
  const calls = [];
  window.fetch = async (url, options = {}) => {
    const call = { method: options.method || "GET", url: String(url), body: options.body && JSON.parse(options.body) };
    calls.push(call);
    if (call.method !== "GET") return write(call);
    if (call.url === "/api/pickup-reviews") return response(200, fleet.reviews);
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

// ---------- Limites e recusas ----------

const refuse = (detail, status = 409) => () => response(status, { detail });
const optionValues = ($, id) => [...$(id).options].map((item) => item.value);

test("os campos aceitam os mesmos limites que o servidor", async () => {
  const id64 = "a".repeat(64);
  const registerHub = { "hub-identifier": "novo", "hub-name": "Novo", "hub-latitude": "40.6", "hub-longitude": "-8.6", "hub-capacity": "3" };
  const registerBike = { "bike-identifier": "bike-2", "bike-hub": "forum" };
  for (const [fields, submit, id, accepted, refused] of [
    [registerHub, "hub-submit", "hub-identifier", [id64, "Hub_1-a"], ["", `${id64}a`, "hub/a", "hub a", "fórum"]],
    [registerHub, "hub-submit", "hub-name", ["N"], ["", "   "]],
    [registerHub, "hub-submit", "hub-latitude", ["-90", "90", "0"], ["", "-90.0001", "90.0001"]],
    [registerHub, "hub-submit", "hub-longitude", ["-180", "180", "0"], ["", "-180.0001", "180.0001"]],
    [registerHub, "hub-submit", "hub-capacity", ["1"], ["", "0", "-1", "1.5"]],
    [registerBike, "bike-submit", "bike-identifier", [id64], ["", `${id64}a`, "mober/bike-1"]],
    [registerBike, "bike-submit", "bike-hub", ["estacao"], [""]],
    [{}, "battery-submit", "battery-percent", ["0", "100"], ["", "-1", "101", "80.5"]],
  ])
    for (const value of [...accepted, ...refused]) {
      const { $, writes } = await setup();
      manageButton($, "bike-1").click();
      Object.entries({ ...fields, [id]: value }).forEach(([field, text]) => { $(field).value = text; });
      $(submit).click();
      await flush();
      assert.equal(writes().length, accepted.includes(value) ? 1 : 0, `${id} = "${value}"`);
    }

  const { $ } = await setup();
  assert.equal($("hub-name").maxLength, 100); // o jsdom não aplica este limite a valores postos por código
});

test("só se escolhem hubs ativos com vagas e, ao mover, diferentes do atual", async () => {
  const { $ } = await setup({
    hubs: [hub("forum"), hub("ultima-vaga", { freeSlots: 1 }), hub("cheio", { freeSlots: 0 }), hub("inativo", { active: false })],
    bikes: [bike("bike-1"), bike("bike-2", { status: "MANUTENCAO", hubIdentifier: null })],
  });

  assert.deepEqual(optionValues($, "bike-hub"), ["", "forum", "ultima-vaga"]);
  manageButton($, "bike-1").click();
  assert.deepEqual(optionValues($, "move-hub"), ["", "ultima-vaga"]);
  manageButton($, "bike-2").click();
  assert.deepEqual(optionValues($, "activate-hub"), ["", "forum", "ultima-vaga"]);
});

test("sem hubs com vagas explica porquê e não deixa registar uma bicicleta", async () => {
  const { $, type, writes } = await setup({ hubs: [hub("forum", { freeSlots: 0 })] });
  type("bike-identifier", "bike-2");
  $("bike-submit").click();
  await flush();

  assert.equal($("bike-hub").options[0].textContent, "Nenhum hub ativo com vagas");
  assert.equal(writes().length, 0);
});

test("sem hubs nem bicicletas as listas dizem que estão vazias", async () => {
  const { rows } = await setup({ hubs: [], bikes: [] });

  assert.deepEqual(rows("hubs-body"), ["Ainda não há hubs registados."]);
  assert.deepEqual(rows("bikes-body"), ["Nenhuma bicicleta encontrada."]);
});

test("uma bateria a 0 % não aparece como desconhecida", async () => {
  const { rows } = await setup({ bikes: [bike("bike-1", { batteryPercent: 0 })] });

  assert.match(rows("bikes-body")[0], /[^\d]0 %/);
});

test("uma recusa por dados desatualizados mostra o motivo e o estado real da bicicleta", async () => {
  const page = await setup({
    write: () => {
      page.fleet.bikes = [bike("bike-1", { status: "RESERVADA" })];
      return refuse("Só se movem bicicletas DISPONIVEL; esta está RESERVADA")();
    },
  });
  const { $, rows, type } = page;
  manageButton($, "bike-1").click();
  type("move-hub", "estacao", "change");
  $("move-submit").click();
  await flush();

  assert.match($("manage-msg").textContent, /esta está RESERVADA/);
  assert.match($("manage-msg").className, /\berror\b/);
  assert.match(rows("bikes-body")[0], /Reservada/);
  assert.equal($("manage-card").hidden, false);
  assert.deepEqual(visibleActions($), []);
  assert.equal($("manage-none").hidden, false);
  assert.equal($("manage-close").disabled, false);
});

test("uma falha do servidor mantém o painel e o que foi escrito, para tentar de novo", async () => {
  const { $, type, calls } = await setup({ write: refuse("Serviço indisponível", 503) });
  manageButton($, "bike-1").click();
  type("battery-percent", "95");
  $("battery-submit").click();
  await flush();

  assert.match($("manage-msg").textContent, /Serviço indisponível/);
  assert.equal($("battery-percent").value, "95");
  assert.equal($("battery-submit").disabled, false);
  assert.equal(calls.filter((call) => call.method === "GET").length, 3); // não voltou a pedir as listas
});

test("um registo recusado não apaga o que foi escrito", async () => {
  const { $, type } = await setup({ write: refuse("Já existe uma bicicleta com este identificador") });
  type("bike-identifier", "bike-1");
  type("bike-hub", "estacao", "change");
  $("bike-submit").click();
  await flush();

  assert.match($("bike-msg").textContent, /Já existe uma bicicleta/);
  assert.equal($("bike-identifier").value, "bike-1");
  assert.equal($("bike-hub").value, "estacao");
  assert.equal($("bike-submit").disabled, false);
});

test("enquanto espera pela resposta não envia outro pedido nem abre outra bicicleta", async () => {
  let answer;
  const { $, writes } = await setup({
    bikes: [bike("bike-1"), bike("bike-2")],
    write: () => new Promise((resolve) => { answer = resolve; }),
  });
  manageButton($, "bike-1").click();
  $("deactivate-btn").click();
  $("deactivate-btn").click();
  manageButton($, "bike-2").click();
  await flush();

  assert.equal(writes().length, 1);
  assert.match($("manage-title").textContent, /bike-1/);
  answer(response(200, {}));
  await flush();
  manageButton($, "bike-2").click();
  assert.match($("manage-title").textContent, /bike-2/);
  assert.equal($("deactivate-btn").disabled, false);
});

test("cancelar a retirada, ou fechar o painel, não envia nada", async () => {
  const { $, writes } = await setup();
  manageButton($, "bike-1").click();
  $("retire-btn").click();
  $("retire-no").click();
  assert.equal($("retire-confirm").hidden, true);

  $("retire-btn").click();
  $("manage-close").click();
  assert.equal($("manage-card").hidden, true);
  manageButton($, "bike-1").click();

  assert.equal($("retire-confirm").hidden, true); // abre sempre sem a confirmação a meio
  assert.equal(writes().length, 0);
});

test("o foco vai para o painel ao abrir e volta à bicicleta ao fechar", async () => {
  const { $, window } = await setup();
  manageButton($, "bike-1").click();
  assert.equal(window.document.activeElement, $("manage-title"));

  $("manage-close").click();
  assert.equal(window.document.activeElement, manageButton($, "bike-1"));
});

test("os nomes aparecem como texto, mesmo com HTML", async () => {
  const { $, rows } = await setup({ hubs: [hub("forum", { name: "<img src=x> & <b>Fórum</b>" })] });

  assert.match(rows("hubs-body")[0], /<img src=x> & <b>Fórum<\/b>/);
  assert.equal($("content").querySelector("img, b"), null);
});

test("se a frota não carregar mostra o erro, e Atualizar tenta outra vez", async () => {
  const { $, window, rows, type } = await setup();
  const working = window.fetch;
  type("f-hub", "estacao", "change");
  window.fetch = async () => response(503);
  $("reload-btn").click();
  await flush();
  assert.match($("load-msg").textContent, /Não foi possível carregar a frota/);

  window.fetch = working;
  $("reload-btn").click();
  await flush();
  assert.equal($("load-msg").textContent, "");
  assert.equal(rows("hubs-body").length, 2);
  assert.equal($("f-hub").value, "estacao"); // o filtro mantém-se
});

// ---------- Levantamentos por verificar ----------

const reviewButton = ($, attribute, requestId) => $("reviews-body").querySelector(`button[${attribute}="${requestId}"]`);

test("lista os levantamentos por verificar com a bicicleta, o posto e a hora do pedido", async () => {
  for (const role of ["ADMIN", "OPERATOR"]) {
    const { $, rows } = await setup({
      role, reviews: [review("r-1", "bike-7"), review("r-2", "bike-8", { hub: null })],
    });

    assert.equal($("reviews-count").textContent, "2", role);
    const [first, second] = rows("reviews-body");
    assert.match(first, /bike-7.*Fórum.*Confirmar bloqueio/);
    assert.match(second, /bike-8.*Fora de um hub/);
  }
});

test("sem levantamentos por verificar a lista diz que está vazia", async () => {
  const { $, rows } = await setup();

  assert.equal($("reviews-count").textContent, "0");
  assert.deepEqual(rows("reviews-body"), ["Nenhum levantamento por verificar."]);
});

test("confirmar o bloqueio pede confirmação, envia o pedido e atualiza as listas", async () => {
  const page = await setup({
    reviews: [review("r-1", "bike-7")],
    write: () => {
      page.fleet.reviews = [];
      return response(204);
    },
  });
  const { $, rows, writes } = page;

  reviewButton($, "data-review", "r-1").click();
  assert.equal(writes().length, 0); // primeiro pergunta
  reviewButton($, "data-review-yes", "r-1").click();
  await flush();

  assert.deepEqual(writes().map((call) => [call.method, call.url]),
    [["POST", "/api/pickup-reviews/r-1/confirm-secured"]]);
  assert.match($("reviews-msg").textContent, /bike-7 confirmado/);
  assert.deepEqual(rows("reviews-body"), ["Nenhum levantamento por verificar."]);
});

test("cancelar a confirmação do bloqueio não envia nada", async () => {
  const { $, writes } = await setup({ reviews: [review("r-1", "bike-7")] });

  reviewButton($, "data-review", "r-1").click();
  reviewButton($, "data-review-no", "r-1").click();

  assert.equal(writes().length, 0);
  assert.ok(reviewButton($, "data-review", "r-1"));
});

test("pedir e cancelar a confirmação mantém o foco do teclado na linha", async () => {
  const { $, window } = await setup({ reviews: [review("r-1", "bike-7")] });

  reviewButton($, "data-review", "r-1").click();
  assert.equal(window.document.activeElement, reviewButton($, "data-review-no", "r-1"));

  reviewButton($, "data-review-no", "r-1").click();
  assert.equal(window.document.activeElement, reviewButton($, "data-review", "r-1"));
});

test("uma recusa da confirmação mostra o motivo e a lista atualizada", async () => {
  const page = await setup({
    reviews: [review("r-1", "bike-7")],
    write: () => {
      page.fleet.reviews = [];
      return refuse("O levantamento não aguarda revisão manual.")();
    },
  });
  const { $, rows } = page;

  reviewButton($, "data-review", "r-1").click();
  reviewButton($, "data-review-yes", "r-1").click();
  await flush();

  assert.match($("reviews-msg").textContent, /não aguarda revisão manual/);
  assert.match($("reviews-msg").className, /\berror\b/);
  assert.deepEqual(rows("reviews-body"), ["Nenhum levantamento por verificar."]);
});

test("se os levantamentos por verificar não carregarem, a frota aparece na mesma", async () => {
  const { $, window, rows } = await setup();
  const working = window.fetch;
  window.fetch = async (url, options) =>
    String(url) === "/api/pickup-reviews" ? response(503) : working(url, options);
  $("reload-btn").click();
  await flush();

  assert.match($("reviews-msg").textContent, /Não foi possível carregar os levantamentos por verificar/);
  assert.equal($("load-msg").textContent, "");
  assert.equal(rows("hubs-body").length, 2);

  window.fetch = working;
  $("reload-btn").click();
  await flush();

  assert.equal($("reviews-msg").textContent, "");
});
