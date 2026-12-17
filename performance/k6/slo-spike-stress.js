import { check, sleep } from "k6";
import exec from "k6/execution";
import { Counter, Rate, Trend } from "k6/metrics";
import { credentials, expect, local, login, mapPath, params, register, request, validMap, validProfile } from "./api.js";

if (!local) throw new Error("O pico está limitado a ambientes locais");
const bike = __ENV.TEST_BIKE;
const write = Boolean(bike || __ENV.ADMIN_PASSWORD || __ENV.ADMIN_EMAIL);
if (write && (!bike || !__ENV.ADMIN_PASSWORD || !__ENV.ADMIN_EMAIL)) {
  throw new Error("Escritas exigem TEST_BIKE, ADMIN_EMAIL e ADMIN_PASSWORD");
}
// Uma janela sem pedidos válidos também deve reprovar a recuperação.
const windows = {};
const windowLatency = [];
for (let i = 1; i <= 6; i++) {
  windowLatency.push(new Trend(`slo03_recovery_${i * 10}s`, true));
  windows[`recovery_samples{window:${i}}`] = ["count>0"];
}
const peak = new Trend("slo03_peak_duration", true);
const auth = new Trend("slo02_auth_stress_duration", true);
const patch = new Trend("slo06_fleet_write_duration", true);
const writes = new Counter("fleet_writes");
const recovery = new Trend("slo03_recovery_availability_duration", true);
const recoveryErrors = new Rate("slo03_recovery_5xx_rate");
const recovered = new Counter("recovery_samples");
const strict = new Rate("critical_checks");

function ramp(exec, initial, target) {
  return { executor: "ramping-vus", exec, stages: [
    { duration: "10s", target: initial }, { duration: "10s", target },
    { duration: "30s", target }, { duration: "10s", target: 0 },
  ] };
}

export const options = {
  scenarios: {
    couriers_map_peak: ramp("courierMapPeakFlow", write ? 15 : 17, write ? 140 : 150),
    auth_cpu_stress: ramp("authStressFlow", 5, 30),
    ...(write && { fleet_locks_stress: ramp("fleetLocksStressFlow", 2, 10) }),
    recovery_check: {
      executor: "constant-vus", exec: "recoveryFlow", vus: 10, startTime: "60s", duration: "60s",
    },
  },
  thresholds: {
    http_req_failed: ["rate<0.01"],
    checks: ["rate>0.99"],
    "checks{scenario:auth_cpu_stress}": ["rate==1"],
    critical_checks: ["rate==1"],
    slo03_server_5xx_rate: ["rate<0.01"],
    slo03_peak_duration: ["p(95)<1000"],
    "slo03_peak_duration{route:map}": ["p(95)<1000"],
    "slo03_peak_duration{route:profile}": ["p(95)<1000"],
    "slo03_peak_duration{route:status}": ["p(95)<1000"],
    slo02_auth_stress_duration: ["p(95)<2000"],
    slo03_recovery_5xx_rate: ["rate==0"],
    slo03_recovery_availability_duration: ["p(95)<=450"],
    "slo03_recovery_availability_duration{window:6}": ["p(95)<=450"],
    ...windows,
    ...(write && {
      fleet_writes: ["count>0"], slo06_fleet_write_duration: ["p(95)<=350"],
    }),
  },
};

const batteryPath = "/bicycles/" + encodeURIComponent(bike) + "/battery";

export function setup() {
  const run = Date.now();
  const user = credentials(run, "peak");
  register(user);
  const token = login(user);
  if (!write) {
    console.log("Pico de leitura e autenticação. SLO-06 não avaliado.");
    return { token, user, run };
  }
  const admin = login({ email: __ENV.ADMIN_EMAIL, password: __ENV.ADMIN_PASSWORD });
  const result = request("GET", "/bicycles/" + encodeURIComponent(bike), null, params(admin));
  expect(result, "dedicated available bike with restorable battery", r => r.status === 200 &&
    r.json("fleetId") === bike && r.json("status") === "DISPONIVEL" && Number.isInteger(r.json("batteryPercent")));
  return { token, user, run, admin, original: result.json("batteryPercent") };
}

export function courierMapPeakFlow({ token, user }) {
  const options = params(token);
  try {
    const status = request("GET", "/status", null, options);
    peak.add(status.timings.duration, { route: "status" });
    expect(status, "peak status", r => r.status === 200 && r.json("status") === "ok", strict);
    const me = request("GET", "/users/me", null, options);
    peak.add(me.timings.duration, { route: "profile" });
    expect(me, "own profile", r => validProfile(r, user.email), strict);
    const map = request("GET", mapPath, null, options);
    peak.add(map.timings.duration, { route: "map" });
    expect(map, "peak map", validMap, strict);
  } finally { sleep(0.5); }
}

export function authStressFlow({ user, run }) {
  try {
    if (__ITER % 3 === 0) register(credentials(run, `stress-${__VU}-${__ITER}`), auth);
    else login(user, auth);
  } finally { sleep(0.5); }
}

function updateBattery(admin, batteryPercent) {
  const res = request("PATCH", batteryPath, { batteryPercent }, params(admin));
  expect(res, "battery persisted", r => r.status === 200 &&
    r.json("fleetId") === bike && r.json("batteryPercent") === batteryPercent, strict);
  return res.timings.duration;
}

export function fleetLocksStressFlow({ admin }) {
  try {
    const hubs = request("GET", "/hubs", null, params(admin));
    peak.add(hubs.timings.duration, { route: "hubs" });
    expect(hubs, "stress hubs", r => r.status === 200);
    patch.add(updateBattery(admin, 75 + ((__VU + __ITER) % 25)));
    writes.add(1);
  } finally { sleep(0.5); }
}

export function teardown(data) {
  if (data.admin) updateBattery(data.admin, data.original);
}

export function recoveryFlow({ token }) {
  const window = String(1 + Math.floor((Date.now() - exec.scenario.startTime) / 10000));
  const map = request("GET", mapPath, null, params(token));
  recoveryErrors.add(map.status >= 500);
  recovery.add(map.timings.duration, { window });
  windowLatency[Number(window) - 1]?.add(map.timings.duration);
  const ok = check(map, { "recovery availability": r => {
    try { return validMap(r); } catch { return false; }
  } });
  strict.add(ok);
  if (ok) recovered.add(1, { window });
  sleep(1);
}
