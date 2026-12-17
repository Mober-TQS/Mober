import test from "node:test";
import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import { JSDOM, VirtualConsole } from "jsdom";

const staticDir = new URL("../backend/src/main/resources/static/", import.meta.url);
const html = await readFile(new URL("courier-history.html", staticDir), "utf8");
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

function sampleRides() {
  return [
    {
      id: 101,
      startedAt: "2026-05-01T09:00:00Z",
      endedAt: "2026-05-01T09:30:00Z",
      bicycleFleetId: "bike-12",
      pickupHub: { identifier: "hub-1", name: "Estação Central" },
      returnHub: { identifier: "hub-2", name: "Campus" },
      distanceKm: 4.5,
      pricePerKm: 0.2,
      lateFeeAmount: 0,
      reservationFeeApplied: 0.5,
      totalCost: 1.4,
      paymentStatus: "SUCCEEDED",
      depositStatus: "RELEASED",
      depositAmount: 10.0,
    },
    {
      id: 102,
      startedAt: "2026-05-02T14:00:00Z",
      endedAt: "2026-05-02T14:20:00Z",
      bicycleFleetId: "bike-18",
      pickupHub: { identifier: "hub-2", name: "Campus" },
      returnHub: null,
      distanceKm: 2.0,
      pricePerKm: 0.2,
      lateFeeAmount: 0,
      reservationFeeApplied: 0,
      totalCost: 0.4,
      paymentStatus: "FAILED",
      depositStatus: "AUTHORIZED",
      depositAmount: 10.0,
    },
  ];
}

function samplePayments() {
  return [
    {
      id: 501,
      type: "RIDE_CHARGE",
      amount: 1.4,
      status: "SUCCEEDED",
      createdAt: "2026-05-01T09:30:05Z",
      usageId: 101,
      reservationId: null,
    },
    {
      id: 502,
      type: "RESERVATION_FEE",
      amount: 0.5,
      status: "SUCCEEDED",
      createdAt: "2026-05-01T08:50:00Z",
      usageId: null,
      reservationId: 77,
    },
    {
      id: 503,
      type: "RIDE_CHARGE",
      amount: 0.4,
      status: "FAILED",
      createdAt: "2026-05-02T14:20:05Z",
      usageId: 102,
      reservationId: null,
    },
  ];
}

async function setup({
  role = "COURIER",
  loggedIn = true,
  rides = () => response(200, sampleRides()),
  payments = () => response(200, samplePayments()),
} = {}) {
  const redirects = [];
  const virtualConsole = new VirtualConsole();
  virtualConsole.on("jsdomError", (error) => redirects.push(error.message));
  const dom = new JSDOM(html, {
    url: "http://localhost:8080/courier-history.html",
    runScripts: "outside-only",
    virtualConsole,
  });
  openWindows.push(dom.window);
  if (loggedIn) {
    dom.window.sessionStorage.setItem(
      "mober-session",
      JSON.stringify({ token: "test-token", user: { id: 4, name: "Rita", role } }),
    );
  }
  const calls = [];
  dom.window.fetch = async (url, options = {}) => {
    const target = String(url);
    calls.push({ url: target, ...options });
    if (target === "/api/rides/me") return rides();
    if (target === "/api/payments/me") return payments();
    return response(404, { detail: "Not found" });
  };
  globalThis.Mober = dom.window.eval(`${apiScript};Mober`);
  globalThis.window = dom.window;
  globalThis.document = dom.window.document;
  await import(new URL(`js/courier-history.js?test=${sequence++}`, staticDir));
  await flush();

  const $ = (id) => dom.window.document.getElementById(id);
  return { dom, $, calls, redirects };
}

test("só o estafeta acede à página e redireciona outros perfis ou sessões vazias", async () => {
  for (const options of [{ role: "OPERATOR" }, { role: "ADMIN" }, { loggedIn: false }]) {
    const { redirects, calls } = await setup(options);
    assert.equal(redirects.length, 1, JSON.stringify(options));
    assert.match(redirects[0], /navigation/i);
    assert.equal(calls.length, 0);
  }
});

test("menu do estafeta destaca Histórico com aria-current=page", async () => {
  const { $, calls } = await setup();
  const historyLink = $("topbar").querySelector('nav a[href="courier-history.html"]');
  const mapLink = $("topbar").querySelector('nav a[href="map.html"]');
  assert.equal(mapLink.textContent, "Mapa");
  assert.equal(historyLink.textContent, "Histórico");
  assert.equal(historyLink.getAttribute("aria-current"), "page");

  assert.equal(calls.some((c) => c.url === "/api/rides/me" && c.headers.Authorization === "Bearer test-token"), true);
  assert.equal(calls.some((c) => c.url === "/api/payments/me" && c.headers.Authorization === "Bearer test-token"), true);
});

test("apresenta resumo, viagens concluídas, devolução por avaria e pagamentos", async () => {
  const { $ } = await setup();

  assert.equal($("stat-rides").textContent, "2");
  assert.equal($("stat-spent").textContent, "1,80 €");
  assert.equal($("stat-deposits-active").textContent, "1");
  assert.equal($("stat-deposits-released").textContent, "1");

  const rideRows = $("rides-body").querySelectorAll("tr");
  assert.equal(rideRows.length, 2);
  assert.match(rideRows[0].textContent, /bike-12/);
  assert.match(rideRows[0].textContent, /Estação Central/);
  assert.match(rideRows[0].textContent, /Campus/);
  assert.match(rideRows[0].textContent, /4,50 km/);
  assert.match(rideRows[0].textContent, /1,40 €/);
  assert.match(rideRows[0].textContent, /Libertada/);

  // Viagem fechada por avaria (returnHub === null)
  assert.match(rideRows[1].textContent, /bike-18/);
  assert.match(rideRows[1].textContent, /Devolução por avaria/);
  assert.match(rideRows[1].textContent, /Falhado/);
  assert.match(rideRows[1].textContent, /Ativa/);

  const paymentRows = $("payments-body").querySelectorAll("tr");
  assert.equal(paymentRows.length, 3);
  assert.match(paymentRows[0].textContent, /Viagem/);
  assert.match(paymentRows[0].textContent, /1,40 €/);
  assert.match(paymentRows[0].textContent, /Viagem #101/);
  assert.match(paymentRows[1].textContent, /Taxa de reserva/);
  assert.match(paymentRows[1].textContent, /Reserva #77/);
});

test("mostra estados vazios em português quando não há viagens nem pagamentos", async () => {
  const { $ } = await setup({
    rides: () => response(200, []),
    payments: () => response(200, []),
  });

  assert.equal($("stat-rides").textContent, "0");
  assert.equal($("stat-spent").textContent, "0,00 €");
  assert.equal($("stat-deposits-active").textContent, "0");
  assert.equal($("stat-deposits-released").textContent, "0");
  assert.match($("rides-body").textContent, /Ainda não tens viagens concluídas/);
  assert.match($("payments-body").textContent, /Ainda não existem pagamentos ou cauções registados/);
});

test("filtros de estado e tipo filtram as tabelas e botão Atualizar recarrega dados", async () => {
  const { $, dom, calls } = await setup();

  $("ride-status-filter").value = "FAILED";
  $("ride-status-filter").dispatchEvent(new dom.window.Event("change"));
  assert.equal($("rides-body").querySelectorAll("tr").length, 1);
  assert.match($("rides-body").textContent, /bike-18/);

  $("payment-type-filter").value = "RESERVATION_FEE";
  $("payment-type-filter").dispatchEvent(new dom.window.Event("change"));
  assert.equal($("payments-body").querySelectorAll("tr").length, 1);
  assert.match($("payments-body").textContent, /Reserva #77/);

  $("payment-type-filter").value = "";
  $("payment-status-filter").value = "FAILED";
  $("payment-status-filter").dispatchEvent(new dom.window.Event("change"));
  assert.equal($("payments-body").querySelectorAll("tr").length, 1);
  assert.match($("payments-body").textContent, /Viagem #102/);

  const beforeReload = calls.length;
  $("reload-btn").click();
  await flush();
  assert.equal(calls.length, beforeReload + 2);
});

test("erro da API é apresentado em #msg sem quebrar a página", async () => {
  const { $ } = await setup({
    rides: () => response(503),
    payments: () => response(200, []),
  });

  assert.equal($("msg").getAttribute("role"), "status");
  assert.match($("msg").className, /\berror\b/);
  assert.match($("msg").textContent, /indisponível/i);
  assert.match($("rides-body").textContent, /Ainda não tens viagens concluídas/);
});

test("apresenta e filtra movimentos de caução com etiquetas e badges em português", async () => {
  const depositEvents = [
    {
      id: 601,
      type: "DEPOSIT_HOLD",
      amount: 10.0,
      status: "AUTHORIZED",
      createdAt: "2026-05-03T10:00:00Z",
      usageId: null,
      reservationId: null,
    },
    {
      id: 602,
      type: "DEPOSIT_RELEASE",
      amount: 10.0,
      status: "RELEASED",
      createdAt: "2026-05-03T10:30:00Z",
      usageId: null,
      reservationId: null,
    },
    {
      id: 603,
      type: "DEPOSIT_CAPTURE",
      amount: 10.0,
      status: "CAPTURED",
      createdAt: "2026-05-04T11:00:00Z",
      usageId: null,
      reservationId: null,
    },
  ];
  const { $, dom } = await setup({
    rides: () => response(200, []),
    payments: () => response(200, depositEvents),
  });

  const rows = $("payments-body").querySelectorAll("tr");
  assert.equal(rows.length, 3);

  assert.match(rows[0].textContent, /Autorização de caução/);
  assert.equal(rows[0].querySelector(".badge.warn").textContent, "Ativa");
  assert.match(rows[0].textContent, /—$/);

  assert.match(rows[1].textContent, /Libertação de caução/);
  assert.equal(rows[1].querySelector(".badge.ok").textContent, "Libertada");

  assert.match(rows[2].textContent, /Retenção de caução/);
  assert.equal(rows[2].querySelector(".badge.bad").textContent, "Retida");

  for (const [type, expected] of [
    ["DEPOSIT_HOLD", /Autorização de caução/],
    ["DEPOSIT_RELEASE", /Libertação de caução/],
    ["DEPOSIT_CAPTURE", /Retenção de caução/],
  ]) {
    $("payment-type-filter").value = type;
    $("payment-status-filter").value = "";
    $("payment-type-filter").dispatchEvent(new dom.window.Event("change"));
    assert.equal($("payments-body").querySelectorAll("tr").length, 1);
    assert.match($("payments-body").textContent, expected);
  }

  for (const [status, expected] of [
    ["AUTHORIZED", /Ativa/],
    ["RELEASED", /Libertada/],
    ["CAPTURED", /Retida/],
  ]) {
    $("payment-type-filter").value = "";
    $("payment-status-filter").value = status;
    $("payment-status-filter").dispatchEvent(new dom.window.Event("change"));
    assert.equal($("payments-body").querySelectorAll("tr").length, 1);
    assert.match($("payments-body").textContent, expected);
  }
});
