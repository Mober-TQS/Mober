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

async function setup(fetchHandler, { geolocation, loggedIn = true, role = "COURIER", reservations } = {}) {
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
      JSON.stringify({ token: "test-token", user: { name: "Rita", role } }),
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
  globalThis.fetch = (url, options) => String(url).startsWith("/api/reservations")
    ? reservations ? reservations(url, options) : response(204)
    : fetchHandler(url, options);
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

const bikeHub = () => [{ identifier: "hub-42", name: "Central", latitude: 40, longitude: -8,
  availableCount: 1, distanceKm: null, bikes: [{ fleetId: "bike-7", battery: 80 }] }];
const booking = () => ({ id: 1, status: "ATIVA", bicycleFleetId: "bike-7",
  hub: { identifier: "hub-42", name: "Central" }, expiresAt: new Date(Date.now() - 1000).toISOString() });

test("pesquisa substitutas, mantém localização e permite regressar à vista habitual", async () => {
  const calls = [];
  const { $ } = await setup(async (url) => {
    calls.push(String(url));
    return response(200, String(url).includes("/replacements") ? bikeHub() : []);
  }, { geolocation: { getCurrentPosition(success) { success({ coords: { latitude: 40, longitude: -8 } }); } } });
  $("location").click();
  await flush(); await flush();
  $("replacement-mode").click();
  await flush(); await flush();
  const url = new URL(calls.at(-1), "http://localhost");
  assert.equal(url.pathname, "/api/hubs/availability/replacements");
  assert.equal(url.searchParams.get("latitude"), "40");
  assert.equal(url.searchParams.get("longitude"), "-8");
  assert.equal($("replacement-mode").getAttribute("aria-pressed"), "true");
  // A resposta usada neste teste não tem distância, logo está fora do raio.
  assert.match($("stations").textContent, /Não há bicicletas para troca num raio/);
  $("show-all").click();
  $("stations").querySelector("button").click();
  assert.match($("details").textContent, /bike-7 · 80%/);
  $("replacement-mode").click();
  await flush(); await flush();
  assert.equal(new URL(calls.at(-1), "http://localhost").pathname, "/api/hubs/availability");
  assert.equal($("replacement-mode").getAttribute("aria-pressed"), "false");
});

test("pesquisa de troca sem localização informa lista vazia e permite tentar após erro", async () => {
  let fails = false;
  const { $ } = await setup(async (url) => {
    if (String(url).includes("/replacements") && fails) throw new Error("Sem ligação");
    return response(200, []);
  });
  $("replacement-mode").click();
  await flush(); await flush();
  assert.match($("location-status").textContent, /sem ordenação por distância/i);
  assert.match($("stations").textContent, /Não há bicicletas elegíveis para troca/);
  fails = true;
  $("refresh").click();
  await flush(); await flush();
  assert.match($("notice").textContent, /Sem ligação/);
  fails = false;
  $("refresh").click();
  await flush(); await flush();
  assert.match($("notice").textContent, /Não foram encontradas bicicletas elegíveis/);
});

test("reserva a bicicleta escolhida com autenticação e atualiza o mapa", async () => {
  const calls = [];
  let available = true;
  const { $ } = await setup(async () => response(200, available ? bikeHub() : []), {
    reservations: async (url, options) => {
      calls.push({ url, options });
      if (options.method === "POST") { available = false; return response(201, booking()); }
      return response(204);
    },
  });
  $("stations").querySelector("button").click();
  $("details").querySelector("button").click();
  await flush(); await flush();
  const post = calls.find((call) => call.options.method === "POST");
  assert.equal(post.options.headers.Authorization, "Bearer test-token");
  assert.deepEqual(JSON.parse(post.options.body), { bicycleFleetId: "bike-7" });
  assert.match($("reservation-status").textContent, /Reserva confirmada/);
  assert.match($("reservation-status").textContent, /bike-7.*Central/);
  assert.match($("reservation-status").textContent, /Levanta até/);
  assert.equal($("count").textContent, "0");
});

test("recupera reserva ativa e impede nova reserva", async () => {
  const { $ } = await setup(async () => response(200, bikeHub()), {
    reservations: async () => response(200, booking()),
  });
  assert.match($("reservation-status").textContent, /bike-7.*Central/);
  $("stations").querySelector("button").click();
  assert.equal($("details").querySelector("button").disabled, true);
});

test("reconcilia conflitos e erros de rede com o estado do servidor", async () => {
  let postCount = 0;
  let hasReservation = false;
  const { $ } = await setup(async () => response(200, bikeHub()), {
    reservations: async (_url, options) => {
      if (options.method === "POST") {
        postCount++;
        if (postCount === 1) return response(409, { code: "BICYCLE_NOT_ELIGIBLE", detail: "Indisponível" });
        hasReservation = true;
        throw new Error("Ligação interrompida");
      }
      return hasReservation ? response(200, booking()) : response(204);
    },
  });
  $("stations").querySelector("button").click();
  $("details").querySelector("button").click();
  await flush(); await flush();
  assert.match($("reservation-status").textContent, /deixou de estar disponível/);
  $("details").querySelector("button").click();
  await flush(); await flush();
  assert.match($("reservation-status").textContent, /Ligação interrompida/);
  assert.match($("reservation-status").textContent, /bike-7.*Central/);
  assert.equal($("details").querySelector("button").disabled, true);
});

test("falha ao consultar reserva impede pedidos até atualizar", async () => {
  let fail = true;
  const { $ } = await setup(async () => response(200, bikeHub()), {
    reservations: async () => fail ? response(503) : response(204),
  });
  $("stations").querySelector("button").click();
  assert.equal($("details").querySelector("button").disabled, true);
  assert.match($("reservation-status").textContent, /temporariamente indisponível/);
  fail = false;
  $("refresh").click();
  await flush(); await flush();
  assert.equal($("details").querySelector("button").disabled, false);
});

test("outros papéis consultam o mapa sem poder reservar", async () => {
  const { $ } = await setup(async () => response(200, bikeHub()), {
    role: "ADMIN", reservations: () => assert.fail("não deve consultar reservas"),
  });
  assert.equal($("reservation-panel").hidden, true);
  $("stations").querySelector("button").click();
  assert.equal($("details").querySelector("button"), null);
});

test("conflito de reserva ativa atualiza a reserva apresentada", async () => {
  let conflict = false;
  const { $ } = await setup(async () => response(200, bikeHub()), {
    reservations: async (_url, options) => {
      if (options.method === "POST") {
        conflict = true;
        return response(409, { code: "ACTIVE_RESERVATION_EXISTS", detail: "Já tens uma reserva ativa." });
      }
      return conflict ? response(200, booking()) : response(204);
    },
  });
  $("stations").querySelector("button").click();
  $("details").querySelector("button").click();
  await flush(); await flush();
  assert.match($("reservation-status").textContent, /Já tens uma reserva ativa/);
  assert.match($("reservation-status").textContent, /bike-7.*Central/);
  assert.equal($("details").querySelector("button").disabled, true);
});

test("impede pedidos repetidos enquanto a reserva está em curso", async () => {
  let finish;
  let posts = 0;
  const { $ } = await setup(async () => response(200, bikeHub()), {
    reservations: async (_url, options) => {
      if (options.method !== "POST") return response(204);
      posts++;
      return new Promise((resolve) => { finish = resolve; });
    },
  });
  $("stations").querySelector("button").click();
  const button = $("details").querySelector("button");
  button.click();
  $("details").querySelector("button").click();
  assert.equal(posts, 1);
  finish(response(201, booking()));
  await flush(); await flush();
  assert.match($("reservation-status").textContent, /Reserva confirmada/);
});

test("deixa de apresentar confirmação quando a reserva já não está ativa", async () => {
  const { $ } = await setup(async () => response(200, bikeHub()), {
    reservations: async (_url, options) => options.method === "POST"
      ? response(201, booking()) : response(204),
  });
  $("stations").querySelector("button").click();
  $("details").querySelector("button").click();
  await flush(); await flush();
  assert.match($("reservation-status").textContent, /Reserva confirmada/);
  $("refresh").click();
  await flush(); await flush();
  assert.match($("reservation-status").textContent, /Não tens uma reserva ativa/);
  assert.doesNotMatch($("reservation-status").textContent, /Reserva confirmada/);
});
