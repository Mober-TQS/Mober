import test from "node:test";
import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import { JSDOM, VirtualConsole } from "jsdom";

const staticDir = new URL("../backend/src/main/resources/static/", import.meta.url);
const html = await readFile(new URL("map.html", staticDir), "utf8");
const apiScript = await readFile(new URL("js/api.js", staticDir), "utf8");
const flush = () => new Promise((resolve) => setImmediate(resolve));
const response = (status, body) => ({
  status,
  ok: status >= 200 && status < 300,
  json: async () => body,
});

let sequence = 0;

async function setup(fetchHandler, { geolocation, loggedIn = true } = {}) {
  // O jsdom não navega: cada redirecionamento chega aqui como "not implemented"
  const redirects = [];
  const virtualConsole = new VirtualConsole();
  virtualConsole.on("jsdomError", (error) => redirects.push(error.message));
  const dom = new JSDOM(html, {
    url: "http://localhost:8080/map.html",
    runScripts: "outside-only",
    virtualConsole,
  });
  if (loggedIn)
    dom.window.sessionStorage.setItem(
      "mober-session",
      JSON.stringify({ token: "test-token", user: { name: "Rita", role: "COURIER" } }),
    );
  dom.window.fetch = (...args) => globalThis.fetch(...args);
  globalThis.Mober = dom.window.eval(`${apiScript};Mober`);
  globalThis.window = dom.window;
  globalThis.document = dom.window.document;
  Object.defineProperty(globalThis, "navigator", {
    value: dom.window.navigator,
    configurable: true,
  });
  globalThis.requestAnimationFrame = (callback) => callback();
  globalThis.fetch = fetchHandler;
  if (geolocation)
    Object.defineProperty(dom.window.navigator, "geolocation", {
      value: geolocation,
    });
  await import(new URL(`js/map.js?test=${sequence++}`, staticDir));
  await flush();
  const $ = (id) => dom.window.document.getElementById(id);
  return { dom, $, redirects };
}

test("sem sessão vai para o login e não consulta os postos", async () => {
  const { $, redirects } = await setup(() => assert.fail("não deve chamar a API"), {
    loggedIn: false,
  });
  assert.equal(redirects.length, 1);
  assert.match(redirects[0], /navigation/i);
  assert.equal($("stations").querySelectorAll("button").length, 0);
});

test("usa a sessão das outras páginas e mostra a lista real", async () => {
  const calls = [];
  const { $ } = await setup(async (url, options) => {
    calls.push({ url, options });
    return response(200, [
      {
        identifier: "hub-42",
        name: "Central",
        latitude: 40,
        longitude: -8,
        availableCount: 1,
        distanceKm: null,
        bikes: [{ fleetId: "bike-7", battery: 80 }],
      },
    ]);
  });
  assert.equal(calls[0].url, "/api/hubs/availability");
  assert.equal(calls[0].options.headers.Authorization, "Bearer test-token");
  assert.match($("topbar").textContent, /Encontrar bicicleta/);
  $("stations").querySelector("button").click();
  assert.match($("details").textContent, /Bicicleta bike-7 · 80%/);
});

test("503 e sessão expirada são apresentadas sem inventar postos", async () => {
  let status = 503;
  const { $, dom, redirects } = await setup(async () => response(status));
  assert.match($("notice").textContent, /temporariamente indisponível/);
  assert.equal($("count").textContent, "0");
  status = 401;
  $("refresh").click();
  await flush();
  assert.match($("notice").textContent, /sessão expirou/i);
  assert.equal(dom.window.sessionStorage.getItem("mober-session"), null);
  assert.equal(redirects.length, 1);
});

test("lista vazia e erro de rede na consulta dão informação útil", async () => {
  let networkError = false;
  const { $ } = await setup(async () => {
    if (networkError) throw new Error("Sem ligação");
    return response(200, []);
  });
  assert.match($("notice").textContent, /Não foram encontrados postos/);
  networkError = true;
  $("refresh").click();
  await flush();
  assert.match($("notice").textContent, /Sem ligação/);
  assert.equal($("count").textContent, "0");
});

test("localização recusada mantém a consulta autenticada utilizável", async () => {
  const { $ } = await setup(async () => response(200, [{ identifier: "hub-1", name: "Central", distanceKm: null, bikes: [], availableCount: 0 }]), { geolocation: {
    getCurrentPosition(success, failure) { failure({ code: 1 }); },
  } });
  $("location").click();
  await flush(); await flush();
  assert.match($("location-status").textContent, /Localização recusada/);
  assert.equal($("count").textContent, "1");
  assert.equal($("location").disabled, false);
});

test("localização permitida é enviada à API", async () => {
  const calls = [];
  const { $ } = await setup(
    async (url) => {
      calls.push(url);
      return response(200, []);
    },
    { geolocation: {
      getCurrentPosition(success) {
        success({ coords: { latitude: 40.6435, longitude: -8.6389 } });
      },
    } },
  );
  $("location").click();
  await flush();
  await flush();
  assert.match(
    $("location-status").textContent,
    /Ordenado pela tua localização/,
  );
  const url = new URL(calls.at(-1), "http://localhost");
  assert.equal(url.searchParams.get("latitude"), "40.6435");
  assert.equal(url.searchParams.get("longitude"), "-8.6389");

});

test("o raio configurável filtra postos reais e permite ver todos", async () => {
  const { $ } = await setup(async () => response(200, [
        { identifier: "a", name: "Perto", distanceKm: 5, bikes: [], availableCount: 0 },
        { identifier: "b", name: "Longe", distanceKm: 6, bikes: [], availableCount: 0 },
      ]), { geolocation: {
    getCurrentPosition(success) { success({ coords: { latitude: 40, longitude: -8 } }); },
  } });
  $("location").click();
  await flush(); await flush();
  assert.equal($("count").textContent, "1");
  assert.match($("stations").textContent, /Perto/);
  assert.doesNotMatch($("stations").textContent, /Longe/);
  $("radius").value = "1";
  $("radius").dispatchEvent(new window.Event("change"));
  assert.match($("stations").textContent, /Não há postos num raio de 1 km/);
  $("show-all").click();
  assert.equal($("count").textContent, "2");
  $("radius").value = "7";
  $("radius").dispatchEvent(new window.Event("change"));
  assert.equal($("count").textContent, "2");
  assert.equal($("show-all").getAttribute("aria-pressed"), "false");
  $("radius").value = "0";
  $("radius").dispatchEvent(new window.Event("change"));
  assert.equal($("radius").value, "7");
  assert.match($("radius-status").textContent, /Indica um raio/);
});
