import http from "k6/http";
import { check, sleep } from "k6";
import { Trend, Rate } from "k6/metrics";

const BASE_URL = __ENV.BASE_URL || "http://localhost:8080";
const ADMIN_EMAIL = __ENV.ADMIN_EMAIL || "admin@mober.pt";
const ADMIN_PASSWORD = __ENV.ADMIN_PASSWORD || "";

// Métricas separadas por área de stress (SLO-02, SLO-03, SLO-04, SLO-06)
const peakDuration = new Trend("slo03_peak_duration", true);
const authStressDuration = new Trend("slo02_auth_stress_duration", true);
const fleetWriteDuration = new Trend("slo06_fleet_write_duration", true);
const recoveryAvailabilityDuration = new Trend("slo03_recovery_availability_duration", true);
const serverErrors = new Rate("slo03_server_5xx_rate");
const recoveryServerErrors = new Rate("slo03_recovery_5xx_rate");

let cachedCourierToken = null;
let cachedAdminToken = null;

export const options = {
  scenarios: {
    // 1. Estafetas em mapa/RBAC (~78% do pico: 140 VUs)
    couriers_map_peak: {
      executor: "ramping-vus",
      exec: "courierMapPeakFlow",
      startTime: "0s",
      stages: [
        { duration: "10s", target: 15 },
        { duration: "10s", target: 140 },
        { duration: "30s", target: 140 },
        { duration: "10s", target: 10 },
      ],
    },
    // 2. Picos de autenticação / CPU BCrypt (~17% do pico: 30 VUs)
    auth_cpu_stress: {
      executor: "ramping-vus",
      exec: "authStressFlow",
      startTime: "0s",
      stages: [
        { duration: "10s", target: 5 },
        { duration: "10s", target: 30 },
        { duration: "30s", target: 30 },
        { duration: "10s", target: 0 },
      ],
    },
    // 3. Operadores/Admin com escritas e locks FOR UPDATE na BD (~5% do pico: 10 VUs)
    fleet_locks_stress: {
      executor: "ramping-vus",
      exec: "fleetLocksStressFlow",
      startTime: "0s",
      stages: [
        { duration: "10s", target: 2 },
        { duration: "10s", target: 10 },
        { duration: "30s", target: 10 },
        { duration: "10s", target: 0 },
      ],
    },
    // 4. Janela de recuperação de 60s logo após o pico (SLO-03: recuperação <= 60s)
    recovery_check: {
      executor: "constant-vus",
      exec: "recoveryFlow",
      vus: 10,
      startTime: "60s",
      duration: "60s",
    },
  },
  thresholds: {
    slo03_server_5xx_rate: ["rate<0.01"],                // SLO-03: erros 5xx < 1% no pico total (180 VUs)
    slo03_peak_duration: ["p(95)<1000"],                 // SLO-03: mapa/API < 1.0s sob pico
    slo02_auth_stress_duration: ["p(95)<2000"],          // Registo/Login sob stress CPU (observação BCrypt)
    slo03_recovery_5xx_rate: ["rate==0"],                // SLO-03: zero erros após recuperação
    slo03_recovery_availability_duration: ["p(95)<=450"], // SLO-03/04: mapa volta a <= 450ms em <= 60s
    checks: ["rate>0.99"],
    ...(ADMIN_PASSWORD ? { slo06_fleet_write_duration: ["p(95)<=350"] } : {}), // SLO-06: <= 350ms
  },
};

export function setup() {
  const email = `k6-spike-${Date.now()}@mober.test`;
  const password = "k6-password-123";

  const regRes = http.post(
    `${BASE_URL}/api/auth/register`,
    JSON.stringify({ name: "K6 Spike Courier", email, password }),
    { headers: { "Content-Type": "application/json" } }
  );
  check(regRes, { "setup register 201": (r) => r.status === 201 });

  const loginRes = http.post(
    `${BASE_URL}/api/auth/login`,
    JSON.stringify({ email, password }),
    { headers: { "Content-Type": "application/json" } }
  );
  check(loginRes, { "setup login 200": (r) => r.status === 200 });

  let adminToken = null;
  let fleetIds = [];
  if (ADMIN_PASSWORD) {
    const adminLogin = http.post(
      `${BASE_URL}/api/auth/login`,
      JSON.stringify({ email: ADMIN_EMAIL, password: ADMIN_PASSWORD }),
      { headers: { "Content-Type": "application/json" } }
    );
    if (adminLogin.status === 200) {
      adminToken = adminLogin.json("token");
      const bikesRes = http.get(`${BASE_URL}/api/bicycles`, {
        headers: { Authorization: `Bearer ${adminToken}` },
      });
      if (bikesRes.status === 200) {
        fleetIds = (bikesRes.json() || [])
          .filter((b) => b.status === "DISPONIVEL")
          .slice(0, 5)
          .map((b) => b.fleetId);
      }
    }
  }

  return { token: loginRes.json("token"), email, password, adminToken, fleetIds };
}

function getCourierToken(data) {
  if (!cachedCourierToken) cachedCourierToken = data.token;
  return cachedCourierToken;
}

function getAdminToken(data) {
  if (!cachedAdminToken) cachedAdminToken = data.adminToken;
  return cachedAdminToken;
}

export function courierMapPeakFlow(data) {
  const authHeaders = { headers: { Authorization: `Bearer ${getCourierToken(data)}` } };

  const statusRes = http.get(`${BASE_URL}/api/status`);
  serverErrors.add(statusRes.status >= 500);
  peakDuration.add(statusRes.timings.duration);
  check(statusRes, { "peak status 200": (r) => r.status === 200 });

  const meRes = http.get(`${BASE_URL}/api/users/me`, authHeaders);
  serverErrors.add(meRes.status >= 500);
  peakDuration.add(meRes.timings.duration);
  check(meRes, { "peak users/me 200": (r) => r.status === 200 });

  const availRes = http.get(
    `${BASE_URL}/api/hubs/availability?latitude=40.6405&longitude=-8.6538`,
    authHeaders
  );
  serverErrors.add(availRes.status >= 500);
  peakDuration.add(availRes.timings.duration);
  check(availRes, { "peak availability 200": (r) => r.status === 200 });

  sleep(0.5);
}

export function authStressFlow(data) {
  const headers = { "Content-Type": "application/json" };

  // Alterna entre login existente e registo de conta nova para pressionar CPU/BCrypt + BD
  if (__ITER % 3 === 0) {
    const uniqueEmail = `k6-stress-${__VU}-${__ITER}-${Date.now()}@mober.test`;
    const regRes = http.post(
      `${BASE_URL}/api/auth/register`,
      JSON.stringify({ name: `K6 Stress ${__VU}`, email: uniqueEmail, password: "k6-password-123" }),
      { headers }
    );
    serverErrors.add(regRes.status >= 500);
    authStressDuration.add(regRes.timings.duration);
    check(regRes, { "stress register 201": (r) => r.status === 201 });
  } else {
    const loginRes = http.post(
      `${BASE_URL}/api/auth/login`,
      JSON.stringify({ email: data.email, password: data.password }),
      { headers }
    );
    serverErrors.add(loginRes.status >= 500);
    authStressDuration.add(loginRes.timings.duration);
    check(loginRes, { "stress login 200": (r) => r.status === 200 });
  }

  sleep(0.5);
}

export function fleetLocksStressFlow(data) {
  const adminToken = getAdminToken(data);
  if (!adminToken) {
    // Sem credenciais ADMIN, faz leitura autenticada de disponibilidade
    courierMapPeakFlow(data);
    return;
  }

  const authHeaders = {
    headers: {
      Authorization: `Bearer ${adminToken}`,
      "Content-Type": "application/json",
    },
  };

  const hubsRes = http.get(`${BASE_URL}/api/hubs`, authHeaders);
  serverErrors.add(hubsRes.status >= 500);
  peakDuration.add(hubsRes.timings.duration);
  check(hubsRes, { "stress hubs 200": (r) => r.status === 200 });

  if (data.fleetIds.length > 0) {
    const fleetId = data.fleetIds[(__VU + __ITER) % data.fleetIds.length];
    const battery = 75 + ((__ITER * 5) % 25);
    const patchRes = http.patch(
      `${BASE_URL}/api/bicycles/${fleetId}/battery`,
      JSON.stringify({ batteryPercent: battery }),
      authHeaders
    );
    serverErrors.add(patchRes.status >= 500);
    fleetWriteDuration.add(patchRes.timings.duration);
    check(patchRes, { "stress battery patch 200": (r) => r.status === 200 });
  }

  sleep(0.5);
}

export function recoveryFlow(data) {
  const authHeaders = { headers: { Authorization: `Bearer ${getCourierToken(data)}` } };

  const availRes = http.get(
    `${BASE_URL}/api/hubs/availability?latitude=40.6405&longitude=-8.6538`,
    authHeaders
  );
  recoveryServerErrors.add(availRes.status >= 500);
  recoveryAvailabilityDuration.add(availRes.timings.duration);
  check(availRes, { "recovery availability 200": (r) => r.status === 200 });

  sleep(1);
}
