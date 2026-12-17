import test from "node:test";
import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import { JSDOM, VirtualConsole } from "jsdom";

const staticDir = new URL("../backend/src/main/resources/static/", import.meta.url);
const apiScript = await readFile(new URL("js/api.js", staticDir), "utf8");
const HOUR = 60 * 60 * 1000;
const response = (status, body) => ({
  status,
  ok: status >= 200 && status < 300,
  json: async () => body,
});
const inFuture = (ms) => new Date(Date.now() + ms).toISOString();
const renewed = { token: "new-token", expiresAt: inFuture(12 * HOUR), user: { id: 9, name: "Eva", role: "COURIER" } };

const openWindows = [];
test.afterEach(() => { while (openWindows.length) openWindows.pop().close(); });

function setup({ expiresIn, refresh = () => response(200, renewed) }) {
  // O jsdom não navega: cada redirecionamento chega aqui como "not implemented"
  const redirects = [];
  const virtualConsole = new VirtualConsole();
  virtualConsole.on("jsdomError", (error) => redirects.push(error.message));
  const dom = new JSDOM("<!DOCTYPE html><body></body>", {
    url: "http://localhost:8080/map.html",
    runScripts: "outside-only",
    virtualConsole,
  });
  openWindows.push(dom.window);
  dom.window.sessionStorage.setItem("mober-session", JSON.stringify({
    token: "old-token", expiresAt: inFuture(expiresIn), user: { id: 9, name: "Eva", role: "COURIER" },
  }));
  const calls = [];
  dom.window.fetch = async (url, options = {}) => {
    calls.push({ url: String(url), token: options.headers.Authorization });
    return String(url) === "/api/auth/refresh" ? refresh() : response(200, { status: "UP" });
  };
  const Mober = dom.window.eval(`${apiScript};Mober`);
  return { Mober, calls, redirects };
}

test("a menos de 1 h do fim, a sessão é renovada antes do pedido e o pedido já usa o token novo", async () => {
  const { Mober, calls } = setup({ expiresIn: 30 * 60 * 1000 });

  await Mober.api.status();

  assert.deepEqual(calls, [
    { url: "/api/auth/refresh", token: "Bearer old-token" },
    { url: "/api/status", token: "Bearer new-token" },
  ]);
  assert.equal(Mober.getSession().token, "new-token");
  assert.equal(Mober.getSession().expiresAt, renewed.expiresAt);
});

test("com mais de 1 h pela frente, a sessão não é renovada", async () => {
  const { Mober, calls } = setup({ expiresIn: 5 * HOUR });

  await Mober.api.status();

  assert.deepEqual(calls, [{ url: "/api/status", token: "Bearer old-token" }]);
  assert.equal(Mober.getSession().token, "old-token");
});

test("pedidos em paralelo partilham uma única renovação", async () => {
  const { Mober, calls } = setup({ expiresIn: 10 * 60 * 1000 });

  await Promise.all([Mober.api.status(), Mober.api.me(), Mober.api.status()]);

  assert.equal(calls.filter((c) => c.url === "/api/auth/refresh").length, 1);
  assert.equal(calls.length, 4);
  assert.ok(calls.slice(1).every((c) => c.token === "Bearer new-token"));
});

test("se a renovação for recusada (401), a sessão termina e o pedido não chega a ser feito", async () => {
  const { Mober, calls, redirects } = setup({ expiresIn: 10 * 60 * 1000, refresh: () => response(401, {}) });

  await assert.rejects(Mober.api.status(), /sessão expirou/);

  assert.deepEqual(calls.map((c) => c.url), ["/api/auth/refresh"]);
  assert.equal(Mober.getSession(), null);
  assert.equal(redirects.length, 1);
  assert.match(redirects[0], /navigation/i);
});

test("se a renovação falhar por outro motivo, o pedido segue com o token atual", async () => {
  const { Mober, calls } = setup({ expiresIn: 10 * 60 * 1000, refresh: () => response(503, {}) });

  await Mober.api.status();

  assert.deepEqual(calls.map((c) => c.url), ["/api/auth/refresh", "/api/status"]);
  assert.equal(calls[1].token, "Bearer old-token");
  assert.equal(Mober.getSession().token, "old-token");
});

test("o login não dispara a renovação de uma sessão antiga", async () => {
  const { Mober, calls } = setup({ expiresIn: 10 * 60 * 1000 });
  calls.length = 0;

  await Mober.api.login("eva@mober.test", "x").catch(() => {});

  assert.deepEqual(calls.map((c) => c.url), ["/api/auth/login"]);
});
