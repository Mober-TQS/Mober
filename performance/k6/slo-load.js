import http from "k6/http";
import { check, sleep } from "k6";
import { Trend, Rate } from "k6/metrics";

const BASE_URL = __ENV.BASE_URL || "http://localhost:8080";
const TEST_RESERVATIONS = __ENV.TEST_RESERVATIONS === "true";

// Métricas dedicadas por SLO (docs/SLOs_mober.md)
const registerDuration = new Trend("slo02_register_duration", true);
const loginDuration = new Trend("slo02_login_duration", true);
const rbacDuration = new Trend("slo02_rbac_duration", true);
const availabilityDuration = new Trend("slo04_availability_duration", true);
const reservationDuration = new Trend("slo05_reservation_duration", true);
const serverErrors = new Rate("slo03_server_5xx_rate");

let cachedReturningToken = null;

export const options = {
  scenarios: {
    // 20 estafetas já registados a usar a plataforma em ciclo normal
    returning_couriers: {
      executor: "ramping-vus",
      exec: "returningCourierFlow",
      stages: [
        { duration: "15s", target: 20 },
        { duration: "30s", target: 20 },
        { duration: "15s", target: 0 },
      ],
    },
    // 5 novos estafetas em paralelo a criar conta e a executar o mesmo fluxo
    new_registrations: {
      executor: "ramping-vus",
      exec: "newRegistrationFlow",
      stages: [
        { duration: "15s", target: 5 },
        { duration: "30s", target: 5 },
        { duration: "15s", target: 0 },
      ],
    },
  },
  thresholds: {
    http_req_failed: ["rate<0.01"],                   // < 1% de falhas HTTP inesperadas
    slo03_server_5xx_rate: ["rate==0"],               // SLO-02/03: zero erros 5xx sob carga normal
    checks: ["rate>0.99"],                            // > 99% dos checks funcionais passam
    slo02_register_duration: ["p(95)<=1000"],         // SLO-02: registo <= 1.0s (p95)
    slo02_login_duration: ["p(95)<=1000"],            // SLO-02: login <= 1.0s (p95)
    slo02_rbac_duration: ["p(95)<=100"],              // SLO-02: validação RBAC <= 100ms (p95)
    slo04_availability_duration: ["p(95)<=450"],      // SLO-04: mapa <= 450ms (p95)
    ...(TEST_RESERVATIONS
      ? { slo05_reservation_duration: ["p(95)<=500"] } // SLO-05: reserva <= 500ms (p95)
      : {}),
  },
};

export function setup() {
  const email = `k6-courier-${Date.now()}@mober.test`;
  const password = "k6-password-123";

  const regRes = http.post(
    `${BASE_URL}/api/auth/register`,
    JSON.stringify({ name: "K6 Courier", email, password }),
    { headers: { "Content-Type": "application/json" } }
  );
  check(regRes, { "setup register 201": (r) => r.status === 201 });

  return { email, password };
}

function runAuthenticatedFlow(token) {
  const jsonHeaders = { "Content-Type": "application/json" };
  const authHeaders = { headers: { Authorization: `Bearer ${token}` } };

  // 1. Saúde da API (SLO-03)
  const statusRes = http.get(`${BASE_URL}/api/status`);
  serverErrors.add(statusRes.status >= 500);
  check(statusRes, { "status 200": (r) => r.status === 200 });

  // 2. Validação JWT + RBAC (SLO-02: /me 200 e /api/users 403 para COURIER)
  const meRes = http.get(`${BASE_URL}/api/users/me`, authHeaders);
  serverErrors.add(meRes.status >= 500);
  rbacDuration.add(meRes.timings.duration);
  check(meRes, { "users/me 200": (r) => r.status === 200 });

  const forbiddenRes = http.get(`${BASE_URL}/api/users`, {
    headers: { Authorization: `Bearer ${token}` },
    responseCallback: http.expectedStatuses(403),
  });
  serverErrors.add(forbiddenRes.status >= 500);
  rbacDuration.add(forbiddenRes.timings.duration);
  check(forbiddenRes, { "users admin-only 403": (r) => r.status === 403 });

  // 3. Consulta do mapa / disponibilidade em Aveiro (SLO-04)
  const availRes = http.get(
    `${BASE_URL}/api/hubs/availability?latitude=40.6405&longitude=-8.6538`,
    authHeaders
  );
  serverErrors.add(availRes.status >= 500);
  availabilityDuration.add(availRes.timings.duration);
  check(availRes, { "availability 200": (r) => r.status === 200 });

  // 4. Opcional: Reserva (SLO-05) quando SCRUM-54 entrar em dev (TEST_RESERVATIONS=true)
  if (TEST_RESERVATIONS && availRes.status === 200) {
    const hubs = availRes.json();
    const firstBike = hubs?.find((h) => h.bikes?.length > 0)?.bikes?.[0]?.fleetId;
    if (firstBike) {
      const resvRes = http.post(
        `${BASE_URL}/api/reservations`,
        JSON.stringify({ bicycleFleetId: firstBike }),
        {
          headers: { ...jsonHeaders, Authorization: `Bearer ${token}` },
          responseCallback: http.expectedStatuses(201, 409),
        }
      );
      serverErrors.add(resvRes.status >= 500);
      reservationDuration.add(resvRes.timings.duration);
      check(resvRes, { "reservation 201 or 409": (r) => r.status === 201 || r.status === 409 });
    }
  }
}

export function returningCourierFlow(data) {
  if (!cachedReturningToken) {
    const loginRes = http.post(
      `${BASE_URL}/api/auth/login`,
      JSON.stringify({ email: data.email, password: data.password }),
      { headers: { "Content-Type": "application/json" } }
    );
    serverErrors.add(loginRes.status >= 500);
    loginDuration.add(loginRes.timings.duration);
    const ok = check(loginRes, { "login 200": (r) => r.status === 200 });
    if (ok) {
      cachedReturningToken = loginRes.json("token");
    }
  }

  if (cachedReturningToken) {
    runAuthenticatedFlow(cachedReturningToken);
  }
  sleep(1);
}

export function newRegistrationFlow() {
  const uniqueEmail = `k6-new-${__VU}-${__ITER}-${Date.now()}@mober.test`;
  const password = "k6-password-123";

  const regRes = http.post(
    `${BASE_URL}/api/auth/register`,
    JSON.stringify({ name: `K6 New ${__VU}`, email: uniqueEmail, password }),
    { headers: { "Content-Type": "application/json" } }
  );
  serverErrors.add(regRes.status >= 500);
  registerDuration.add(regRes.timings.duration);
  const regOk = check(regRes, { "register 201": (r) => r.status === 201 });

  if (regOk) {
    const loginRes = http.post(
      `${BASE_URL}/api/auth/login`,
      JSON.stringify({ email: uniqueEmail, password }),
      { headers: { "Content-Type": "application/json" } }
    );
    serverErrors.add(loginRes.status >= 500);
    loginDuration.add(loginRes.timings.duration);
    const loginOk = check(loginRes, { "new user login 200": (r) => r.status === 200 });

    if (loginOk) {
      runAuthenticatedFlow(loginRes.json("token"));
    }
  }
  sleep(1);
}
