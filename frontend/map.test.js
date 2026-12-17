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
const openWindows = [];
test.afterEach(() => { while (openWindows.length) openWindows.pop().close(); });

const tariffs = (depositAmount = 10.00, pricePerKm = 0.07) => ({ depositAmount, pricePerKm });

async function setup(fetchHandler, { geolocation, loggedIn = true, role = "COURIER", reservations, rides, pricing, savedPickup } = {}) {
  // O jsdom não navega: cada redirecionamento chega aqui como "not implemented"
  const redirects = [];
  const virtualConsole = new VirtualConsole();
  virtualConsole.on("jsdomError", (error) => redirects.push(error.message));
  const dom = new JSDOM(html, {
    url: "http://localhost:8080/map.html",
    runScripts: "outside-only",
    virtualConsole,
  });
  openWindows.push(dom.window);
  if (loggedIn)
    dom.window.sessionStorage.setItem(
      "mober-session",
      JSON.stringify({ token: "test-token", user: { id: 1, name: "Rita", role } }),
    );
  if (savedPickup) dom.window.localStorage.setItem("mober-pickup-1", JSON.stringify(savedPickup));
  dom.window.fetch = (...args) => globalThis.fetch(...args);
  globalThis.Mober = dom.window.eval(`${apiScript};Mober`);
  globalThis.window = dom.window;
  globalThis.document = dom.window.document;
  Object.defineProperty(globalThis, "navigator", {
    value: dom.window.navigator,
    configurable: true,
  });
  globalThis.requestAnimationFrame = (callback) => callback();
  globalThis.fetch = (url, options) => String(url) === "/api/pricing"
    ? pricing ? pricing(url, options) : response(200, tariffs())
    : String(url).startsWith("/api/rides")
    ? rides ? rides(url, options) : response(204)
    : String(url).startsWith("/api/reservations")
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
  assert.match($("topbar").textContent, /Rita/);
  assert.equal($("topbar").querySelector('nav a[aria-current="page"]').textContent, "Mapa");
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
  assert.deepEqual(JSON.parse(post.options.body),
    { bicycleFleetId: "bike-7", expectedPricePerKm: 0.07, expectedDepositAmount: 10 });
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

test("levanta uma bicicleta disponível e apresenta a utilização ativa", async () => {
  const calls = [];
  let started = false;
  const { $, dom } = await setup(async () => response(200, bikeHub()), {
    rides: async (url, options) => {
      calls.push({ url: String(url), options });
      if (options.method === "POST") {
        started = true;
        const { requestId } = JSON.parse(options.body);
        return response(200, { requestId, outcome: "STARTED" });
      }
      return started ? response(200, { bicycleFleetId: "bike-7" }) : response(204);
    },
  });
  $("stations").querySelector("button").click();
  $("details").querySelector('[aria-label="Levantar bicicleta bike-7"]').click();
  await flush(); await flush();
  const post = calls.find((call) => call.options.method === "POST");
  assert.equal(post.options.headers.Authorization, "Bearer test-token");
  assert.equal(JSON.parse(post.options.body).bicycleFleetId, "bike-7");
  assert.match(JSON.parse(post.options.body).requestId, /^[0-9a-f-]{36}$/);
  assert.match($("ride-status").textContent, /Utilização ativa.*bike-7/);
  assert.match($("pickup-status").textContent, /Levantamento concluído/);
  assert.equal(dom.window.localStorage.getItem("mober-pickup-1"), null);
  assert.equal($("details").querySelector('[aria-label="Levantar bicicleta bike-7"]').disabled, true);
  dom.window.close();
});

test("levanta via HTTP quando o navegador não expõe randomUUID", async () => {
  let requestId;
  const { $, dom } = await setup(async () => response(200, bikeHub()), {
    rides: async (_url, options) => {
      if (options.method !== "POST") return response(204);
      ({ requestId } = JSON.parse(options.body));
      return response(200, { requestId, outcome: "REJECTED" });
    },
  });
  dom.reconfigure({ url: "http://mober.test/map.html" });
  Object.defineProperty(dom.window.crypto, "randomUUID", { value: undefined });
  $("stations").querySelector("button").click();
  $("details").querySelector('[aria-label="Levantar bicicleta bike-7"]').click();
  await flush();
  assert.match(requestId, /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/);
});

test("a bicicleta reservada pode ser levantada pelo painel da reserva", async () => {
  let payload;
  const { $, dom } = await setup(async () => response(200, bikeHub()), {
    reservations: async () => response(200, booking()),
    rides: async (_url, options) => {
      if (options.method === "POST") {
        payload = JSON.parse(options.body);
        return response(202, { requestId: payload.requestId, outcome: "PENDING" });
      }
      return response(204);
    },
  });
  $("reservation-status").querySelector("button").click();
  await flush(); await flush();
  assert.equal(payload.bicycleFleetId, "bike-7");
  assert.match($("pickup-status").textContent, /pendente/i);
  assert.equal($("reservation-status").querySelector("button").disabled, true);
  assert.equal(JSON.parse(dom.window.localStorage.getItem("mober-pickup-1")).requestId, payload.requestId);
  dom.window.close();
});

test("após erro de rede consulta e repete apenas a mesma referência", async () => {
  const posts = [];
  let phase = 0;
  const { $, dom } = await setup(async () => response(200, bikeHub()), {
    rides: async (url, options) => {
      if (String(url).endsWith("/me/active")) return response(204);
      if (options.method === "POST") {
        const payload = JSON.parse(options.body);
        posts.push(payload);
        if (!phase++) throw new Error("Ligação interrompida");
        return response(200, { requestId: payload.requestId, outcome: "REJECTED" });
      }
      return response(404, {});
    },
  });
  $("stations").querySelector("button").click();
  $("details").querySelector('[aria-label="Levantar bicicleta bike-7"]').click();
  await flush(); await flush();
  assert.match($("pickup-status").textContent, /não foi possível confirmar/i);
  assert.equal($("details").querySelector('[aria-label="Levantar bicicleta bike-7"]').disabled, true);
  $("refresh").click();
  await flush(); await flush(); await flush();
  assert.deepEqual(posts[1], posts[0]);
  assert.match($("pickup-status").textContent, /recusado/i);
  assert.equal(dom.window.localStorage.getItem("mober-pickup-1"), null);
  dom.window.close();
});

test("retoma pedido guardado ao abrir o mapa", async () => {
  const saved = { requestId: "712f48e7-1234-4555-8999-123456789abc", bicycleFleetId: "bike-7" };
  const calls = [];
  const { $, dom } = await setup(async () => response(200, bikeHub()), {
    savedPickup: saved,
    rides: async (url, options) => {
      calls.push({ url: String(url), method: options.method });
      if (String(url).endsWith("/me/active")) return response(204);
      return response(202, { requestId: saved.requestId, outcome: "PENDING" });
    },
  });
  assert.ok(calls.some((call) => call.url.endsWith(saved.requestId)));
  assert.equal(calls.some((call) => call.method === "POST"), false);
  assert.match($("pickup-status").textContent, /pendente/i);
  dom.window.close();
});

test("falha ao consultar utilização impede um levantamento", async () => {
  const { $, dom } = await setup(async () => response(200, bikeHub()), {
    rides: async () => response(503),
  });
  $("stations").querySelector("button").click();
  assert.equal($("details").querySelector('[aria-label="Levantar bicicleta bike-7"]').disabled, true);
  assert.match($("ride-status").textContent, /Não foi possível confirmar/);
  dom.window.close();
});

test("erro definitivo é apresentado e permite novo pedido", async () => {
  const { $, dom } = await setup(async () => response(200, bikeHub()), {
    rides: async (_url, options) => options.method === "POST"
      ? response(409, { detail: "A bicicleta já não está disponível." }) : response(204),
  });
  $("stations").querySelector("button").click();
  $("details").querySelector('[aria-label="Levantar bicicleta bike-7"]').click();
  await flush(); await flush();
  assert.match($("pickup-status").textContent, /bicicleta já não está disponível/i);
  assert.equal(dom.window.localStorage.getItem("mober-pickup-1"), null);
  assert.equal($("details").querySelector('[aria-label="Levantar bicicleta bike-7"]').disabled, false);
  dom.window.close();
});

test("mostra bateria atual, desatualizada ou indisponível da utilização", async () => {
  let ride = { bicycleFleetId: "bike-7", batteryPercent: 67.5, batteryStatus: "FRESH" };
  const { $, dom } = await setup(async () => response(200, bikeHub()), {
    rides: async () => response(200, ride),
  });
  assert.match($("ride-status").textContent, /Bateria: 67.5%/);
  ride = { ...ride, batteryStatus: "STALE" };
  $("refresh").click();
  await flush(); await flush();
  assert.match($("ride-status").textContent, /67.5%.*desatualizada/);
  ride = { bicycleFleetId: "bike-7", batteryStatus: "UNAVAILABLE", batteryPercent: null };
  $("refresh").click();
  await flush(); await flush();
  assert.match($("ride-status").textContent, /leitura indisponível/);
  dom.window.close();
});

test("ativa automaticamente a pesquisa na primeira leitura atual de 15%", async () => {
  const calls = [];
  const { $ } = await setup(async (url) => { calls.push(String(url)); return response(200, bikeHub()); }, {
    rides: async () => response(200, { id: 21, bicycleFleetId: "bike-current", batteryPercent: 15, batteryStatus: "FRESH" }),
  });
  assert.equal($("replacement-mode").getAttribute("aria-pressed"), "true");
  assert.ok(calls.some((url) => url.includes("/availability/replacements")));
  assert.match($("low-battery-alert").textContent, /Bateria baixa/);
});

test("primeira leitura abaixo do limiar ativa pesquisa e respeita a escolha manual", async () => {
  let percent = 17;
  const calls = [];
  const { $ } = await setup(async (url) => { calls.push(String(url)); return response(200, bikeHub()); }, {
    rides: async () => response(200, { id: 1, bicycleFleetId: "bike-current", batteryPercent: percent, batteryStatus: "FRESH" }),
  });
  assert.equal($("replacement-mode").getAttribute("aria-pressed"), "false");
  percent = 13;
  $("refresh").click();
  await flush(); await flush(); await flush();
  assert.equal($("replacement-mode").getAttribute("aria-pressed"), "true");
  assert.match($("low-battery-alert").textContent, /Bateria baixa/);
  $("replacement-mode").click();
  await flush(); await flush();
  assert.equal($("replacement-mode").getAttribute("aria-pressed"), "false");
  const before = calls.filter((url) => url.includes("/replacements")).length;
  $("refresh").click();
  await flush(); await flush(); await flush();
  assert.equal($("replacement-mode").getAttribute("aria-pressed"), "false");
  assert.equal(calls.filter((url) => url.includes("/replacements")).length, before);
  percent = 20;
  $("refresh").click();
  await flush(); await flush();
  percent = 14;
  $("refresh").click();
  await flush(); await flush(); await flush();
  assert.equal($("replacement-mode").getAttribute("aria-pressed"), "true");
});

test("leituras desatualizadas e desconhecidas não ativam pesquisa", async () => {
  let status = "STALE";
  let percent = 10;
  const { $ } = await setup(async () => response(200, bikeHub()), {
    rides: async () => response(200, { id: 1, bicycleFleetId: "bike-current", batteryPercent: percent, batteryStatus: status }),
  });
  assert.equal($("replacement-mode").getAttribute("aria-pressed"), "false");
  assert.equal($("low-battery-alert").textContent, "");
  status = "UNAVAILABLE"; percent = null;
  $("refresh").click();
  await flush(); await flush();
  assert.equal($("replacement-mode").getAttribute("aria-pressed"), "false");
  status = "FRESH"; percent = 14;
  $("refresh").click();
  await flush(); await flush(); await flush();
  assert.equal($("replacement-mode").getAttribute("aria-pressed"), "true");
});

test("a pesquisa manual permanece disponível antes do limiar", async () => {
  const { $ } = await setup(async () => response(200, bikeHub()), {
    rides: async () => response(200, { id: 1, bicycleFleetId: "bike-current", batteryPercent: 70, batteryStatus: "FRESH" }),
  });
  $("replacement-mode").click();
  await flush(); await flush();
  assert.equal($("replacement-mode").getAttribute("aria-pressed"), "true");
  assert.equal($("low-battery-alert").textContent, "");
});

test("o aviso aparece mesmo enquanto a pesquisa de postos está pendente", async () => {
  let finishSearch;
  const { $, dom } = await setup(async (url) => {
    if (String(url).includes("/replacements")) {
      return new Promise((resolve) => { finishSearch = resolve; });
    }
    return response(200, bikeHub());
  }, {
    rides: async () => response(200, { id: 21, bicycleFleetId: "bike-current", batteryPercent: 15, batteryStatus: "FRESH" }),
  });
  assert.match($("low-battery-alert").textContent, /Bateria baixa/);
  assert.equal($("replacement-mode").getAttribute("aria-pressed"), "true");
  finishSearch(response(200, bikeHub()));
  await flush(); await flush();
  dom.window.close();
});

test("resposta antiga da utilização não ativa pesquisa após uma leitura mais recente", async () => {
  let finishOld;
  let calls = 0;
  const { $, dom } = await setup(async () => response(200, bikeHub()), {
    rides: async () => {
      calls++;
      if (calls === 2) return new Promise((resolve) => { finishOld = resolve; });
      return response(200, { id: 21, bicycleFleetId: "bike-current", batteryPercent: 30, batteryStatus: "FRESH" });
    },
  });
  $("refresh").click();
  await flush();
  $("refresh").click();
  await flush(); await flush();
  finishOld(response(200, { id: 21, bicycleFleetId: "bike-current", batteryPercent: 10, batteryStatus: "FRESH" }));
  await flush(); await flush();
  assert.equal($("replacement-mode").getAttribute("aria-pressed"), "false");
  assert.equal($("low-battery-alert").textContent, "");
  dom.window.close();
});

test("o limiar é inclusivo e uma nova bicicleta pode ativar a pesquisa", async () => {
  let ride = { id: 21, bicycleFleetId: "bike-current", batteryPercent: 15.01, batteryStatus: "FRESH" };
  const { $, dom } = await setup(async () => response(200, bikeHub()), {
    rides: async () => response(200, ride),
  });
  assert.equal($("replacement-mode").getAttribute("aria-pressed"), "false");
  ride = { ...ride, batteryPercent: 15 };
  $("refresh").click();
  await flush(); await flush();
  assert.equal($("replacement-mode").getAttribute("aria-pressed"), "true");
  $("replacement-mode").click();
  await flush(); await flush();
  ride = { ...ride, bicycleFleetId: "bike-other", batteryPercent: 0 };
  $("refresh").click();
  await flush(); await flush();
  assert.equal($("replacement-mode").getAttribute("aria-pressed"), "true");
  dom.window.close();
});

test("modo de devolução apresenta apenas postos com vagas e permite regressar às bicicletas", async () => {
  const { $ } = await setup(async () => response(200, [
    { identifier: "full", name: "Cheio", freeSlots: 0, availableCount: 1, bikes: [] },
    { identifier: "free", name: "Livre", freeSlots: 1, availableCount: 0, bikes: [] },
  ]));
  assert.equal($("count").textContent, "2");
  $("return-mode").click();
  assert.equal($("return-mode").getAttribute("aria-pressed"), "true");
  assert.equal($("count").textContent, "1");
  assert.match($("stations").textContent, /Livre/);
  assert.doesNotMatch($("stations").textContent, /Cheio/);
  $("stations").querySelector("button").click();
  assert.match($("details").textContent, /1 vaga disponível/);
  $("return-mode").click();
  assert.equal($("count").textContent, "2");
  assert.equal($("details").hidden, true);
});

test("modo de devolução apresenta mensagem quando todos os postos estão cheios", async () => {
  const { $ } = await setup(async () => response(200, [
    { identifier: "full", name: "Cheio", freeSlots: 0, availableCount: 0, bikes: [] },
  ]));
  $("return-mode").click();
  assert.equal($("count").textContent, "0");
  assert.match($("stations").textContent, /Não há postos com vagas/);
});

test("mostra taxa de reserva e caução nos detalhes e na reserva ativa", async () => {
  const { $ } = await setup(async () => response(200, bikeHub()), {
    reservations: async () => response(200, {
      ...booking(),
      reservationFeeAmount: 5.00,
      depositStatus: "AUTHORIZED",
      depositAmount: 10.00,
      pricePerKm: 0.07,
    }),
  });
  assert.match($("reservation-status").textContent, /Taxa de reserva: 5,00 €/);
  assert.match($("reservation-status").textContent, /Caução: 10,00 € \(AUTHORIZED\)/);
  $("stations").querySelector("button").click();
  assert.match($("details").textContent, /5,00 €.*10,00 €/);
});

test("mostra distância, custo estimado e estado da caução na utilização ativa", async () => {
  const { $, dom } = await setup(async () => response(200, [
    { identifier: "hub-free", name: "Estação Livre", freeSlots: 2, availableCount: 1, bikes: [{ fleetId: "bike-7", battery: 80 }] },
  ]), {
    rides: async () => response(200, {
      id: 10,
      bicycleFleetId: "bike-7",
      batteryPercent: 80,
      batteryStatus: "FRESH",
      distanceKm: 12.50,
      estimatedCost: 0.88,
      depositStatus: "AUTHORIZED",
    }),
  });
  assert.match($("ride-status").textContent, /12\.50 km/);
  assert.match($("ride-status").textContent, /0,88 €/);
  assert.match($("ride-status").textContent, /Caução: AUTHORIZED/);
  assert.equal($("ride-return-controls").hidden, false);
  assert.equal($("return-hub-select").value, "hub-free");
  dom.window.close();
});

test("devolve a bicicleta, envia Idempotency-Key e apresenta o resumo completo", async () => {
  const calls = [];
  let active = true;
  const { $, dom } = await setup(async () => response(200, [
    { identifier: "hub-dest", name: "Destino", freeSlots: 3, availableCount: 0, bikes: [] },
  ]), {
    rides: async (url, options) => {
      calls.push({ url: String(url), options });
      if (String(url) === "/api/rides/me/return" && options.method === "POST") {
        active = false;
        return response(200, {
          usageId: 10,
          distanceKm: 10.00,
          pricePerKm: 0.07,
          lateFeeAmount: 0.00,
          reservationFeeApplied: 5.00,
          totalCost: 0.70,
          chargedAmount: 0.00,
          refundedAmount: 4.30,
          depositStatus: "RELEASED",
          paymentStatus: "SUCCEEDED",
        });
      }
      return active
        ? response(200, {
          id: 10,
          bicycleFleetId: "bike-7",
          batteryPercent: 80,
          batteryStatus: "FRESH",
          distanceKm: 10.00,
          estimatedCost: 0.70,
          depositStatus: "AUTHORIZED",
        })
        : response(204);
    },
  });
  $("return-ride-btn").click();
  await flush(); await flush();
  const returnCall = calls.find((call) => call.url === "/api/rides/me/return");
  assert.ok(returnCall);
  assert.equal(returnCall.options.method, "POST");
  assert.match(returnCall.options.headers["Idempotency-Key"], /^[0-9a-f-]{36}$/);
  assert.deepEqual(JSON.parse(returnCall.options.body), { hubId: "hub-dest" });
  assert.equal($("return-summary-panel").hidden, false);
  assert.match($("return-summary-details").textContent, /10\.00 km/);
  assert.match($("return-summary-details").textContent, /0,070 €\/km/);
  assert.match($("return-summary-details").textContent, /Taxa de atraso: 0,00 €/);
  assert.match($("return-summary-details").textContent, /Taxa de reserva aplicada: 5,00 €/);
  assert.match($("return-summary-details").textContent, /Custo total: 0,70 €/);
  assert.match($("return-summary-details").textContent, /Valor cobrado: 0,00 €/);
  assert.match($("return-summary-details").textContent, /Valor reembolsado: 4,30 €/);
  assert.match($("return-summary-details").textContent, /Caução: RELEASED/);
  assert.match($("return-summary-details").textContent, /Pagamento: SUCCEEDED/);
  assert.equal($("retry-payment-btn"), null);
  dom.window.close();
});

test("apresenta botão de repetição quando pagamento falha e atualiza após sucesso", async () => {
  const calls = [];
  let active = true;
  const { $, dom } = await setup(async () => response(200, [
    { identifier: "hub-dest", name: "Destino", freeSlots: 1, availableCount: 0, bikes: [] },
  ]), {
    rides: async (url, options) => {
      calls.push({ url: String(url), options });
      if (String(url) === "/api/rides/me/return") {
        active = false;
        return response(200, {
          usageId: 11,
          distanceKm: 100.00,
          pricePerKm: 0.07,
          lateFeeAmount: 2.00,
          reservationFeeApplied: 5.00,
          totalCost: 9.00,
          chargedAmount: 0.00,
          refundedAmount: 0.00,
          depositStatus: "AUTHORIZED",
          paymentStatus: "FAILED",
        });
      }
      if (String(url) === "/api/rides/me/payment/retry") {
        return response(200, {
          usageId: 11,
          distanceKm: 100.00,
          pricePerKm: 0.07,
          lateFeeAmount: 2.00,
          reservationFeeApplied: 5.00,
          totalCost: 9.00,
          chargedAmount: 4.00,
          refundedAmount: 0.00,
          depositStatus: "RELEASED",
          paymentStatus: "SUCCEEDED",
        });
      }
      return active
        ? response(200, { id: 11, bicycleFleetId: "bike-7", distanceKm: 100.00, estimatedCost: 7.00, depositStatus: "AUTHORIZED" })
        : response(204);
    },
  });
  $("return-mode").click();
  $("stations").querySelector("button").click();
  $("details").querySelector("button").click();
  await flush(); await flush();
  const retryBtn = $("retry-payment-btn");
  assert.ok(retryBtn);
  assert.equal(retryBtn.textContent, "Tentar pagamento novamente");
  retryBtn.click();
  await flush(); await flush();
  const retryCall = calls.find((call) => call.url === "/api/rides/me/payment/retry");
  assert.ok(retryCall);
  assert.equal(retryCall.options.method, "POST");
  assert.match(retryCall.options.headers["Idempotency-Key"], /^[0-9a-f-]{36}$/);
  assert.match($("return-summary-details").textContent, /Valor cobrado: 4,00 €/);
  assert.match($("return-summary-details").textContent, /Caução: RELEASED/);
  assert.match($("return-summary-details").textContent, /Pagamento: SUCCEEDED/);
  assert.equal($("retry-payment-btn"), null);
  dom.window.close();
});

test("após falha de rede na devolução repete a mesma Idempotency-Key e limpa-a após sucesso", async () => {
  const keys = [];
  let active = true;
  let fail = true;
  const summary = {
    usageId: 12, distanceKm: 1.00, pricePerKm: 0.07, lateFeeAmount: 0.00, reservationFeeApplied: 0.00,
    totalCost: 0.07, chargedAmount: 0.07, refundedAmount: 0.00, depositStatus: "RELEASED", paymentStatus: "SUCCEEDED",
  };
  const { $, dom } = await setup(async () => response(200, [
    { identifier: "hub-dest", name: "Destino", freeSlots: 3, availableCount: 0, bikes: [] },
  ]), {
    rides: async (url, options) => {
      if (String(url) === "/api/rides/me/return") {
        keys.push(options.headers["Idempotency-Key"]);
        if (fail) throw new Error("Sem ligação");
        active = false;
        return response(200, summary);
      }
      return active
        ? response(200, { id: 12, bicycleFleetId: "bike-7", distanceKm: 1.00, estimatedCost: 0.07, depositStatus: "AUTHORIZED" })
        : response(204);
    },
  });
  $("return-ride-btn").click();
  await flush(); await flush();
  assert.equal(keys.length, 1);
  assert.match(keys[0], /^[0-9a-f-]{36}$/);
  assert.deepEqual(JSON.parse(dom.window.localStorage.getItem("mober-return-1")), { rideId: 12, idempotencyKey: keys[0] });
  fail = false;
  $("return-ride-btn").click();
  await flush(); await flush();
  assert.equal(keys.length, 2);
  assert.equal(keys[1], keys[0]);
  assert.equal(dom.window.localStorage.getItem("mober-return-1"), null);
  assert.match($("return-summary-details").textContent, /Pagamento: SUCCEEDED/);
  dom.window.close();
});

test("uma recusa definitiva da devolução descarta a Idempotency-Key", async () => {
  const keys = [];
  const { $, dom } = await setup(async () => response(200, [
    { identifier: "hub-dest", name: "Destino", freeSlots: 3, availableCount: 0, bikes: [] },
  ]), {
    rides: async (url, options) => {
      if (String(url) === "/api/rides/me/return") {
        keys.push(options.headers["Idempotency-Key"]);
        return response(409, { detail: "O hub de destino está cheio.", code: "HUB_FULL" });
      }
      return response(200, { id: 13, bicycleFleetId: "bike-7", distanceKm: 1.00, estimatedCost: 0.07, depositStatus: "AUTHORIZED" });
    },
  });
  $("return-ride-btn").click();
  await flush(); await flush();
  assert.equal(dom.window.localStorage.getItem("mober-return-1"), null);
  assert.match($("ride-return-status").textContent, /O hub de destino está cheio\./);
  $("return-ride-btn").click();
  await flush(); await flush();
  assert.equal(keys.length, 2);
  assert.notEqual(keys[1], keys[0]);
  dom.window.close();
});

test("após falha na repetição do pagamento reutiliza a Idempotency-Key e gera outra após resposta", async () => {
  const keys = [];
  let active = true;
  let retryResult = "network";
  const summary = (paymentStatus) => ({
    usageId: 14, distanceKm: 100.00, pricePerKm: 0.07, lateFeeAmount: 2.00, reservationFeeApplied: 5.00,
    totalCost: 9.00, chargedAmount: paymentStatus === "SUCCEEDED" ? 4.00 : 0.00, refundedAmount: 0.00,
    depositStatus: paymentStatus === "SUCCEEDED" ? "RELEASED" : "AUTHORIZED", paymentStatus,
  });
  const { $, dom } = await setup(async () => response(200, [
    { identifier: "hub-dest", name: "Destino", freeSlots: 1, availableCount: 0, bikes: [] },
  ]), {
    rides: async (url, options) => {
      if (String(url) === "/api/rides/me/return") {
        active = false;
        return response(200, summary("FAILED"));
      }
      if (String(url) === "/api/rides/me/payment/retry") {
        keys.push(options.headers["Idempotency-Key"]);
        if (retryResult === "network") throw new Error("Sem ligação");
        if (retryResult === "503") return response(503);
        return response(200, summary(retryResult));
      }
      return active
        ? response(200, { id: 14, bicycleFleetId: "bike-7", distanceKm: 100.00, estimatedCost: 7.00, depositStatus: "AUTHORIZED" })
        : response(204);
    },
  });
  $("return-ride-btn").click();
  await flush(); await flush();
  $("retry-payment-btn").click();
  await flush(); await flush();
  retryResult = "503";
  $("retry-payment-btn").click();
  await flush(); await flush();
  retryResult = "FAILED";
  $("retry-payment-btn").click();
  await flush(); await flush();
  assert.equal(keys.length, 3);
  assert.match(keys[0], /^[0-9a-f-]{36}$/);
  assert.equal(keys[1], keys[0]);
  assert.equal(keys[2], keys[0]);
  assert.match($("return-summary-details").textContent, /Pagamento: FAILED/);
  retryResult = "SUCCEEDED";
  $("retry-payment-btn").click();
  await flush(); await flush();
  assert.equal(keys.length, 4);
  assert.notEqual(keys[3], keys[0]);
  assert.match($("return-summary-details").textContent, /Pagamento: SUCCEEDED/);
  assert.equal($("retry-payment-btn"), null);
  dom.window.close();
});

test("Mober.api.payments consulta /api/payments/me", async () => {
  const calls = [];
  await setup(async (url, options) => {
    calls.push({ url: String(url), options });
    if (String(url) === "/api/payments/me") return response(200, []);
    return response(200, []);
  });
  const result = await globalThis.Mober.api.payments();
  assert.deepEqual(result, []);
  assert.ok(calls.some((call) => call.url === "/api/payments/me"));
});

test("o nível da API prevalece sobre a percentagem truncada nos dois limiares", async () => {
  let ride = { id: 114, bicycleFleetId: "bike-1", batteryStatus: "FRESH", batteryPercent: 15, batteryAlert: "NORMAL" };
  const { $, dom } = await setup(async () => response(200, bikeHub()), {
    rides: async () => response(200, ride),
  });
  assert.equal($("low-battery-alert").textContent, "");
  assert.equal($("replacement-mode").getAttribute("aria-pressed"), "false");
  ride = { ...ride, batteryPercent: 5, batteryAlert: "LOW" };
  $("refresh").click();
  await flush(); await flush();
  assert.match($("low-battery-alert").textContent, /Bateria baixa/);
  assert.equal($("replacement-mode").getAttribute("aria-pressed"), "true");
  dom.window.close();
});

test("passar de aviso preventivo a crítico respeita a escolha manual do estafeta", async () => {
  let ride = { id: 114, bicycleFleetId: "bike-1", batteryStatus: "FRESH", batteryPercent: 15, batteryAlert: "LOW" };
  let searches = 0;
  const { $, dom } = await setup(async (url) => {
    if (String(url).includes("/replacements")) searches++;
    return response(200, bikeHub());
  }, { rides: async () => response(200, ride) });
  assert.equal(searches, 1);
  $("replacement-mode").click();
  await flush(); await flush();
  ride = { ...ride, batteryPercent: 5, batteryAlert: "CRITICAL" };
  for (let i = 0; i < 2; i++) {
    $("refresh").click();
    await flush(); await flush();
    assert.match($("low-battery-alert").textContent, /Bateria crítica.*assistência elétrica/);
    assert.ok($("low-battery-alert").classList.contains("error"));
    assert.equal($("replacement-mode").getAttribute("aria-pressed"), "false");
  }
  assert.equal(searches, 1);
  ride = { ...ride, batteryStatus: "STALE" };
  $("refresh").click();
  await flush(); await flush();
  assert.equal($("low-battery-alert").textContent, "");
  assert.ok(!$("low-battery-alert").classList.contains("error"));
  dom.window.close();
});

test("um salto de 20% para 4% sem classificação da API apresenta só o aviso crítico", async () => {
  let percent = 20;
  let searches = 0;
  const { $, dom } = await setup(async (url) => {
    if (String(url).includes("/replacements")) searches++;
    return response(200, bikeHub());
  }, { rides: async () => response(200, {
    id: 114, bicycleFleetId: "bike-1", batteryStatus: "FRESH", batteryPercent: percent,
  }) });
  percent = 4;
  $("refresh").click();
  await flush(); await flush();
  assert.match($("low-battery-alert").textContent, /Bateria crítica/);
  assert.doesNotMatch($("low-battery-alert").textContent, /Bateria baixa/);
  assert.equal(searches, 1);
  assert.match($("ride-status").textContent, /bike-1/);
  dom.window.close();
});

// ---- Tarifas configuráveis (SCRUM-121) ----

const settle = async () => { for (let i = 0; i < 6; i++) await flush(); };
const openHub = ($) => $("stations").querySelector("button").click();
const reserveButton = ($) => $("details").querySelector('[aria-label="Reservar bicicleta bike-7"]');
const pickupButton = ($) => $("details").querySelector('[aria-label="Levantar bicicleta bike-7"]');
const returnHub = () => [{ identifier: "hub-dest", name: "Destino", freeSlots: 3, availableCount: 0, bikes: [] }];
const priceChanged = () => response(409, { code: "PRICE_CHANGED",
  detail: "A caução ou o preço mudaram. Valores atuais: caução 20,00 € e 0,200 €/km." });
// Tarifas que o teste pode mudar a meio; conta as consultas feitas
const server = (depositAmount = 12.50, pricePerKm = 0.095) => {
  const state = { current: tariffs(depositAmount, pricePerKm), reads: 0 };
  state.handler = async () => { state.reads++; return response(200, state.current); };
  return state;
};

test("mostra a caução e o preço em vigor antes de aceitar, com 3 casas", async () => {
  const { $ } = await setup(async () => response(200, bikeHub()), {
    pricing: async (url, options) => {
      assert.equal(options.headers.Authorization, "Bearer test-token");
      return response(200, tariffs(12.50, 0.001));
    },
  });
  openHub($);
  assert.match($("details").textContent, /caução temporária de 12,50 €/);
  assert.match($("details").textContent, /0,001 €\/km/);
  assert.equal(reserveButton($).disabled, false);
  assert.equal(pickupButton($).disabled, false);
});

test("com reserva ativa mostra os valores da reserva e não os atuais", async () => {
  const { $ } = await setup(async () => response(200, bikeHub()), {
    pricing: async () => response(200, tariffs(40, 0.2)),
    reservations: async () => response(200, { ...booking(), depositStatus: "AUTHORIZED", depositAmount: 25, pricePerKm: 0.095 }),
  });
  openHub($);
  for (const panel of ["reservation-status", "details"]) {
    assert.match($(panel).textContent, /25,00 €/);
    assert.match($(panel).textContent, /0,095 €\/km/);
    assert.doesNotMatch($(panel).textContent, /40,00|0,200|10,00/);
  }
});

test("durante a viagem mostra o preço e a caução da viagem", async () => {
  const { $ } = await setup(async () => response(200, bikeHub()), {
    pricing: async () => response(200, tariffs(40, 0.2)),
    rides: async () => response(200, { id: 1, bicycleFleetId: "bike-7", distanceKm: 1, estimatedCost: 0.1,
      depositStatus: "AUTHORIZED", depositAmount: 25, pricePerKm: 0.095 }),
  });
  assert.match($("ride-status").textContent, /0,095 €\/km/);
  assert.match($("ride-status").textContent, /Caução: 25,00 € \(AUTHORIZED\)/);
});

for (const [situation, reply] of [
  ["erro do servidor", () => response(503)],
  ["resposta sem valores", () => response(200, {})],
]) {
  test(`sem tarifas conhecidas (${situation}) não se reserva nem se levanta sem reserva`, async () => {
    let known = false;
    const posts = [];
    const { $ } = await setup(async () => response(200, bikeHub()), {
      pricing: async () => known ? response(200, tariffs()) : reply(),
      reservations: async (_url, options) => { if (options.method === "POST") posts.push(1); return response(204); },
      rides: async (_url, options) => { if (options.method === "POST") posts.push(1); return response(204); },
    });
    openHub($);
    assert.equal(reserveButton($).disabled, true);
    assert.equal(pickupButton($).disabled, true);
    assert.match($("details").textContent, /Não foi possível obter o preço e a caução/);
    known = true;
    $("refresh").click();
    await settle();
    assert.equal(reserveButton($).disabled, false);
    assert.equal(pickupButton($).disabled, false);
    // Uma consulta falhada depois de haver valores volta a desativar os botões
    known = false;
    $("refresh").click();
    await settle();
    assert.equal(reserveButton($).disabled, true);
    assert.equal(pickupButton($).disabled, true);
    assert.equal(posts.length, 0);
  });
}

test("enquanto as tarifas carregam não anuncia uma falha nem deixa aceitar", async () => {
  let answer;
  const { $ } = await setup(async () => response(200, bikeHub()), {
    pricing: async () => new Promise((resolve) => { answer = resolve; }),
  });
  openHub($);
  assert.match($("details").textContent, /A obter o preço e a caução…/);
  assert.doesNotMatch($("details").textContent, /Não foi possível/);
  assert.equal(reserveButton($).disabled, true);
  assert.equal(pickupButton($).disabled, true);
  answer(response(503));
  await settle();
  assert.match($("details").textContent, /Não foi possível obter o preço e a caução/);
  assert.doesNotMatch($("details").textContent, /A obter/);
  assert.equal(reserveButton($).disabled, true);
  assert.equal(pickupButton($).disabled, true);
});

test("o levantamento de uma reserva não depende das tarifas em vigor", async () => {
  let payload;
  const { $ } = await setup(async () => response(200, bikeHub()), {
    pricing: async () => response(503),
    reservations: async () => response(200, { ...booking(), depositStatus: "AUTHORIZED", depositAmount: 25, pricePerKm: 0.095 }),
    rides: async (_url, options) => {
      if (options.method !== "POST") return response(204);
      payload = JSON.parse(options.body);
      return response(202, { requestId: payload.requestId, outcome: "PENDING" });
    },
  });
  const button = $("reservation-status").querySelector("button");
  assert.equal(button.disabled, false);
  button.click();
  await settle();
  // Envia os valores da reserva: se ela tiver expirado, o servidor não cobra outros sem avisar
  assert.equal(payload.expectedPricePerKm, 0.095);
  assert.equal(payload.expectedDepositAmount, 25);
});

for (const [action, button, status] of [
  ["reservar", reserveButton, "reservation-status"],
  ["levantar", pickupButton, "pickup-status"],
]) {
  test(`409 PRICE_CHANGED ao ${action}: informa, recarrega e o pedido seguinte usa os valores novos`, async () => {
    const bodies = [];
    const tariff = server();
    const change = async (_url, options) => {
      if (options.method !== "POST") return response(204);
      bodies.push(JSON.parse(options.body));
      tariff.current = tariffs(20, 0.2);
      return priceChanged();
    };
    const { $, dom } = await setup(async () => response(200, bikeHub()), {
      pricing: tariff.handler, reservations: change, rides: change,
    });
    openHub($);
    button($).click();
    await settle();
    assert.match($(status).textContent, /A caução ou o preço mudaram/);
    assert.match($("details").textContent, /20,00 €.*0,200 €\/km/);
    assert.equal(dom.window.localStorage.getItem("mober-pickup-1"), null);
    assert.equal(bodies[0].expectedPricePerKm, 0.095);
    assert.equal(bodies[0].expectedDepositAmount, 12.5);
    button($).click();
    await settle();
    assert.equal(bodies[1].expectedPricePerKm, 0.2);
    assert.equal(bodies[1].expectedDepositAmount, 20);
  });
}

test("a repetição após falha de rede envia os mesmos valores e trata o 409", async () => {
  const posts = [];
  const tariff = server();
  const { $, dom } = await setup(async () => response(200, bikeHub()), {
    pricing: tariff.handler,
    rides: async (url, options) => {
      if (String(url).endsWith("/me/active")) return response(204);
      if (options.method !== "POST") return response(404, {});
      posts.push(JSON.parse(options.body));
      if (posts.length === 1) throw new Error("Ligação interrompida");
      return priceChanged();
    },
  });
  openHub($);
  pickupButton($).click();
  await settle();
  const saved = JSON.parse(dom.window.localStorage.getItem("mober-pickup-1"));
  assert.equal(saved.expectedPricePerKm, 0.095);
  assert.equal(saved.expectedDepositAmount, 12.5);
  tariff.current = tariffs(20, 0.2);
  $("refresh").click();
  await settle();
  assert.equal(posts.length, 2);
  assert.deepEqual(posts[1], posts[0]);
  assert.match($("pickup-status").textContent, /A caução ou o preço mudaram/);
  assert.equal(dom.window.localStorage.getItem("mober-pickup-1"), null);
  assert.match($("details").textContent, /20,00 €.*0,200 €\/km/);
});

test("Atualizar, um levantamento e uma devolução recarregam as tarifas", async () => {
  const tariff = server();
  let riding = false;
  const { $ } = await setup(async () => response(200, [...bikeHub(), ...returnHub()]), {
    pricing: tariff.handler,
    rides: async (url, options) => {
      if (String(url) === "/api/rides/me/return") {
        riding = false;
        tariff.current = tariffs(30, 0.3);
        return response(200, { pricePerKm: 0.2, paymentStatus: "SUCCEEDED" });
      }
      if (options.method === "POST") {
        riding = true;
        tariff.current = tariffs(20, 0.2);
        return response(200, { requestId: JSON.parse(options.body).requestId, outcome: "STARTED" });
      }
      return riding ? response(200, { id: 1, bicycleFleetId: "bike-7" }) : response(204);
    },
  });
  openHub($);
  tariff.current = tariffs(15, 0.15);
  $("refresh").click();
  await settle();
  openHub($);
  assert.match($("details").textContent, /15,00 €.*0,150 €\/km/);
  pickupButton($).click();
  await settle();
  openHub($);
  assert.match($("details").textContent, /20,00 €.*0,200 €\/km/);
  $("return-ride-btn").click();
  await settle();
  openHub($);
  assert.match($("details").textContent, /30,00 €.*0,300 €\/km/);
});

test("a expiração da reserva recarrega as tarifas", async () => {
  const tariff = server();
  let expired = false;
  const { $ } = await setup(async () => response(200, bikeHub()), {
    pricing: tariff.handler,
    reservations: async () => expired ? response(204)
      : response(200, { ...booking(), depositAmount: 25, pricePerKm: 0.25, expiresAt: new Date(Date.now() + 50).toISOString() }),
  });
  expired = true;
  tariff.current = tariffs(20, 0.2);
  // O mapa só volta a consultar um segundo depois do prazo
  await new Promise((resolve) => setTimeout(resolve, 1300));
  openHub($);
  assert.match($("details").textContent, /20,00 €.*0,200 €\/km/);
  assert.equal(reserveButton($).disabled, false);
});

test("uma resposta antiga das tarifas não substitui uma mais recente", async () => {
  let finishOld;
  let reads = 0;
  const { $ } = await setup(async () => response(200, bikeHub()), {
    pricing: async () => ++reads === 1
      ? new Promise((resolve) => { finishOld = resolve; })
      : response(200, tariffs(20, 0.2)),
  });
  $("refresh").click();
  await settle();
  finishOld(response(200, tariffs(10, 0.07)));
  await settle();
  openHub($);
  assert.match($("details").textContent, /20,00 €.*0,200 €\/km/);
  assert.doesNotMatch($("details").textContent, /10,00 €/);
});

test("bloqueio temporário e desbloqueio em viagem ativa atualizam o estado e a UI", async () => {
  const calls = [];
  const { $, dom } = await setup(async () => response(200, bikeHub()), {
    rides: async (url, options = {}) => {
      calls.push({ url: String(url), method: options.method || "GET" });
      if (url === "/api/rides/me/lock" && options.method === "POST") {
        return response(200, { bicycleFleetId: "bike-1", bicycleStatus: "EM_USO", lockState: "LOCKED" });
      }
      if (url === "/api/rides/me/unlock" && options.method === "POST") {
        return response(200, { bicycleFleetId: "bike-1", bicycleStatus: "EM_USO", lockState: "UNLOCKED" });
      }
      return response(200, {
        id: 201,
        bicycleFleetId: "bike-1",
        batteryPercent: 60,
        batteryStatus: "FRESH",
        lockState: "UNLOCKED",
      });
    },
  });

  assert.equal($("ride-lock-controls").hidden, false);
  assert.equal($("ride-lock-badge").textContent, "Desbloqueada");
  assert.equal($("lock-ride-btn").hidden, false);
  assert.equal($("lock-ride-btn").disabled, false);
  assert.equal($("unlock-ride-btn").hidden, true);

  $("lock-ride-btn").click();
  await flush(); await flush();
  assert.ok(calls.some((c) => c.url === "/api/rides/me/lock" && c.method === "POST"));
  assert.equal($("ride-lock-badge").textContent, "Bloqueada temporariamente");
  assert.equal($("lock-ride-btn").hidden, true);
  assert.equal($("unlock-ride-btn").hidden, false);
  assert.equal($("unlock-ride-btn").disabled, false);
  assert.match($("ride-lock-status").textContent, /bloqueada temporariamente/i);

  $("unlock-ride-btn").click();
  await flush(); await flush();
  assert.ok(calls.some((c) => c.url === "/api/rides/me/unlock" && c.method === "POST"));
  assert.equal($("ride-lock-badge").textContent, "Desbloqueada");
  assert.equal($("lock-ride-btn").hidden, false);
  assert.equal($("unlock-ride-btn").hidden, true);
  assert.match($("ride-lock-status").textContent, /desbloqueada/i);
  dom.window.close();
});

test("bloqueia desbloqueio com bateria <= 5% (SLO-06) e permite quando bateria é desconhecida", async () => {
  const calls = [];
  let ride = {
    id: 202,
    bicycleFleetId: "bike-2",
    batteryPercent: 5,
    batteryStatus: "FRESH",
    lockState: "LOCKED",
  };
  const { $, dom } = await setup(async () => response(200, bikeHub()), {
    rides: async (url, options = {}) => {
      calls.push({ url: String(url), method: options.method || "GET" });
      return response(200, ride);
    },
  });

  assert.equal($("ride-lock-badge").textContent, "Bloqueada temporariamente");
  assert.equal($("unlock-ride-btn").hidden, false);
  assert.equal($("unlock-ride-btn").disabled, true);
  assert.match($("ride-lock-status").textContent, /SLO-06/);
  $("unlock-ride-btn").click();
  await flush();
  assert.equal(calls.some((c) => c.url === "/api/rides/me/unlock"), false);

  ride = { ...ride, batteryPercent: null, batteryStatus: "UNAVAILABLE" };
  $("refresh").click();
  await flush(); await flush();
  assert.equal($("unlock-ride-btn").disabled, false);
  dom.window.close();
});

test("apresenta erro ProblemDetail e trata estado UNKNOWN sem quebrar a UI", async () => {
  const { $, dom } = await setup(async () => response(200, bikeHub()), {
    rides: async (url, options = {}) => {
      if (url === "/api/rides/me/lock" && options.method === "POST") {
        return response(409, { detail: "A bicicleta não respondeu ao bloqueio." });
      }
      return response(200, {
        id: 203,
        bicycleFleetId: "bike-3",
        batteryPercent: 50,
        batteryStatus: "FRESH",
        lockState: "UNKNOWN",
      });
    },
  });

  assert.equal($("ride-lock-badge").textContent, "Estado de bloqueio desconhecido");
  assert.equal($("lock-ride-btn").hidden, false);
  assert.equal($("unlock-ride-btn").hidden, true);

  $("lock-ride-btn").click();
  await flush(); await flush();
  assert.equal($("ride-lock-badge").textContent, "Estado de bloqueio desconhecido");
  assert.match($("ride-lock-status").textContent, /A bicicleta não respondeu ao bloqueio\./);
  assert.ok($("ride-lock-status").classList.contains("error"));
  dom.window.close();
});

test("falha de desbloqueio por VEHICLE_FAULT pede reporte de avaria, submete POST /api/fault-reports e atualiza estado", async () => {
  const calls = [];
  let ride = {
    id: 204,
    bicycleFleetId: "bike-4",
    batteryPercent: 70,
    batteryStatus: "FRESH",
    lockState: "LOCKED",
  };
  const { $, dom } = await setup(async (url, options = {}) => {
    calls.push({ url: String(url), method: options.method || "GET", body: options.body ? JSON.parse(options.body) : null });
    if (url === "/api/fault-reports" && options.method === "POST") {
      ride = null;
      return response(201, { ticketId: 99, bicycleFleetId: "bike-4" });
    }
    return response(200, bikeHub());
  }, {
    rides: async (url, options = {}) => {
      calls.push({ url: String(url), method: options.method || "GET" });
      if (url === "/api/rides/me/unlock" && options.method === "POST") {
        return response(409, { code: "VEHICLE_FAULT", detail: "Bicicleta com avaria detetada. Reporta a avaria para terminar a utilização." });
      }
      return ride ? response(200, ride) : response(204);
    },
  });

  assert.equal($("fault-report-section").hidden, true);
  $("unlock-ride-btn").click();
  await flush(); await flush();

  assert.match($("ride-lock-status").textContent, /avaria/i);
  assert.ok($("ride-lock-status").classList.contains("error"));
  assert.equal($("fault-report-section").hidden, false);
  assert.equal(dom.window.document.activeElement, $("fault-report-description"));

  // Submissão vazia é bloqueada com mensagem de erro
  $("fault-report-description").value = "   ";
  $("fault-report-form").dispatchEvent(new dom.window.Event("submit", { cancelable: true }));
  await flush();
  assert.match($("fault-report-status").textContent, /descrição da avaria/i);
  assert.ok($("fault-report-status").classList.contains("error"));
  assert.equal(calls.some((c) => c.url === "/api/fault-reports"), false);

  // Submissão válida envia POST /api/fault-reports e atualiza viagem, reserva e postos
  const callsBeforeSubmit = calls.length;
  $("fault-report-description").value = "O bloqueio não abre devido a avaria mecânica.";
  $("fault-report-form").dispatchEvent(new dom.window.Event("submit", { cancelable: true }));
  await flush(); await flush();

  const faultCall = calls.find((c) => c.url === "/api/fault-reports" && c.method === "POST");
  assert.ok(faultCall);
  assert.deepEqual(faultCall.body, { description: "O bloqueio não abre devido a avaria mecânica." });
  assert.equal($("fault-report-section").hidden, true);
  assert.equal($("fault-report-description").value, "");
  assert.match($("fault-report-status").textContent, /Avaria reportada/i);
  assert.ok($("fault-report-status").classList.contains("ok"));

  const postSubmitCalls = calls.slice(callsBeforeSubmit);
  assert.ok(postSubmitCalls.some((c) => c.url === "/api/rides/me/active"));
  assert.ok(postSubmitCalls.some((c) => c.url === "/api/hubs/availability"));
  assert.match($("ride-status").textContent, /Não tens uma utilização ativa/);
  dom.window.close();
});

test("VEHICLE_FAULT sem detail usa mensagem por omissão a pedir reporte de avaria", async () => {
  const { $, dom } = await setup(async () => response(200, bikeHub()), {
    rides: async (url, options = {}) => {
      if (url === "/api/rides/me/unlock" && options.method === "POST") {
        return response(409, { code: "VEHICLE_FAULT" });
      }
      return response(200, {
        id: 205,
        bicycleFleetId: "bike-5",
        batteryPercent: 70,
        batteryStatus: "FRESH",
        lockState: "LOCKED",
      });
    },
  });

  $("unlock-ride-btn").click();
  await flush(); await flush();

  assert.match($("ride-lock-status").textContent, /avaria.*Reporta a avaria/i);
  assert.ok($("ride-lock-status").classList.contains("error"));
  assert.equal($("fault-report-section").hidden, false);
  dom.window.close();
});
