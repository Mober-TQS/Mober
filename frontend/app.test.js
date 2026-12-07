import test from "node:test";
import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import { JSDOM } from "jsdom";

const html = await readFile(new URL("./index.html", import.meta.url), "utf8");
const flush = () => new Promise((resolve) => setImmediate(resolve));
const response = (status, body) => ({
  status,
  ok: status >= 200 && status < 300,
  json: async () => body,
});

let sequence = 0;

async function setup(fetchHandler, geolocation) {
  const dom = new JSDOM(html, { url: "http://localhost:5173/" });
  globalThis.window = dom.window;
  globalThis.document = dom.window.document;
  Object.defineProperty(globalThis, "navigator", {
    value: dom.window.navigator,
    configurable: true,
  });
  globalThis.FormData = dom.window.FormData;
  globalThis.requestAnimationFrame = (callback) => callback();
  globalThis.fetch = fetchHandler;
  if (geolocation)
    Object.defineProperty(dom.window.navigator, "geolocation", {
      value: geolocation,
    });
  await import(`./app.js?test=${sequence++}`);
  const $ = (id) => dom.window.document.getElementById(id);
  return { dom, $ };
}

async function login(
  $,
  email = "courier@example.test",
  password = "password123",
) {
  $("login-form").elements.email.value = email;
  $("login-form").elements.password.value = password;
  $("login-form").dispatchEvent(
    new window.Event("submit", { bubbles: true, cancelable: true }),
  );
  await flush();
  await flush();
}

test("sem sessão não consulta nem apresenta postos fictícios", async () => {
  const { $ } = await setup(() => assert.fail("não deve chamar a API"));
  assert.match($("notice").textContent, /Inicia sessão/);
  assert.equal($("count").textContent, "0");
  assert.equal($("stations").querySelectorAll("button").length, 0);
  assert.equal($("demo-mode"), null);
});

test("login, consulta autenticada, lista real e terminar sessão", async () => {
  const calls = [];
  const { $ } = await setup(async (url, options) => {
    calls.push({ url, options });
    if (url === "/api/auth/login")
      return response(200, { token: "test-token" });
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
  await login($);
  assert.equal($("login-form").hidden, true);
  assert.equal($("logout").hidden, false);
  assert.equal(calls[1].options.headers.Authorization, "Bearer test-token");
  $("stations").querySelector("button").click();
  assert.match($("details").textContent, /Bicicleta bike-7 · 80%/);
  $("logout").click();
  assert.equal($("login-form").hidden, false);
  assert.equal($("logout").hidden, true);
  assert.match($("notice").textContent, /Inicia sessão/);
});

test("credenciais inválidas e erro de rede mantêm o formulário disponível", async () => {
  const { $ } = await setup(async () => response(401));
  await login($);
  assert.match($("notice").textContent, /Email ou palavra-passe incorretos/);
  assert.equal($("login-form").hidden, false);
  assert.equal($("login-form").querySelector("button").disabled, false);
  globalThis.fetch = async () => {
    throw new Error("Rede indisponível");
  };
  await login($);
  assert.match($("notice").textContent, /Rede indisponível/);
});

test("503 e sessão expirada são apresentadas sem inventar postos", async () => {
  let status = 503;
  const { $ } = await setup(async (url) =>
    url === "/api/auth/login"
      ? response(200, { token: "token" })
      : response(status),
  );
  await login($);
  assert.match($("notice").textContent, /temporariamente indisponível/);
  assert.equal($("count").textContent, "0");
  status = 401;
  $("refresh").click();
  await flush();
  assert.match($("notice").textContent, /sessão expirou/i);
  assert.equal($("login-form").hidden, false);
  assert.equal($("logout").hidden, true);
});

test("lista vazia e erro de rede na consulta dão informação útil", async () => {
  let networkError = false;
  const { $ } = await setup(async (url) => {
    if (url === "/api/auth/login") return response(200, { token: "token" });
    if (networkError) throw new Error("Sem ligação");
    return response(200, []);
  });
  await login($);
  assert.match($("notice").textContent, /Não foram encontrados postos/);
  networkError = true;
  $("refresh").click();
  await flush();
  assert.match($("notice").textContent, /Sem ligação/);
  assert.equal($("count").textContent, "0");
});

test("localização recusada mantém a consulta autenticada utilizável", async () => {
  const { $ } = await setup(async (url) => url === "/api/auth/login"
    ? response(200, { token: "token" })
    : response(200, [{ identifier: "hub-1", name: "Central", distanceKm: null, bikes: [], availableCount: 0 }]), {
    getCurrentPosition(success, failure) { failure({ code: 1 }); },
  });
  await login($);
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
      return url === "/api/auth/login"
        ? response(200, { token: "token" })
        : response(200, []);
    },
    {
      getCurrentPosition(success) {
        success({ coords: { latitude: 40.6435, longitude: -8.6389 } });
      },
    },
  );
  await login($);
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
  const { $ } = await setup(async (url) => url === "/api/auth/login"
    ? response(200, { token: "token" })
    : response(200, [
        { identifier: "a", name: "Perto", distanceKm: 5, bikes: [], availableCount: 0 },
        { identifier: "b", name: "Longe", distanceKm: 6, bikes: [], availableCount: 0 },
      ]), {
    getCurrentPosition(success) { success({ coords: { latitude: 40, longitude: -8 } }); },
  });
  await login($);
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
