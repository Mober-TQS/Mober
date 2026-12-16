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
