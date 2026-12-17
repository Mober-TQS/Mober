import { sleep } from "k6";
import { Trend, Counter } from "k6/metrics";
import { local, credentials, expect, login, mapPath, params, register, request, validMap, validProfile } from "./api.js";
import { reservationRace, raceThresholds } from "./reservation.js";

const reservations = __ENV.TEST_RESERVATIONS === "true";
if (reservations && (!local || !__ENV.TEST_BIKE)) throw new Error("TEST_RESERVATIONS exige modo local e TEST_BIKE");
const registration = new Trend("slo02_register_duration", true);
const authentication = new Trend("slo02_login_duration", true);
const profile = new Trend("slo02_profile_duration", true);
const denied = new Trend("slo02_forbidden_duration", true);
const availability = new Trend("slo04_availability_duration", true);
const completed = new Counter("completed_flows");
const accounts = new Counter("registered_accounts");
let session;

function scenario(exec, target) {
  return { executor: "ramping-vus", exec, stages: [
    { duration: "15s", target }, { duration: "30s", target }, { duration: "15s", target: 0 },
  ] };
}

export const options = {
  scenarios: {
    returning_couriers: scenario("returningCourierFlow", 20),
    new_registrations: scenario("newRegistrationFlow", 5),
  },
  thresholds: {
    http_req_failed: ["rate==0"],
    registered_accounts: ["count>1"],
    slo03_server_5xx_rate: ["rate==0"],
    checks: ["rate==1"],
    slo02_register_duration: ["p(95)<=1000"],
    slo02_login_duration: ["p(95)<=1000"],
    slo02_profile_duration: ["p(95)<=100"],
    slo02_forbidden_duration: ["p(95)<=100"],
    slo04_availability_duration: ["p(95)<=450"],
    "completed_flows{scenario:returning_couriers}": ["count>0"],
    "completed_flows{scenario:new_registrations}": ["count>0"],
    ...(reservations && raceThresholds),
  },
};

export function setup() {
  const run = Date.now();
  console.log(`Contas de teste com prefixo k6-${run}-`);
  if (reservations) reservationRace(run);
  const anonymous = request("GET", "/users/me", null, params(null, 401));
  expect(anonymous, "anonymous 401", r => r.status === 401);
  const user = credentials(run, "returning");
  register(user);
  accounts.add(1);
  login(user);
  return { run, user };
}

function flow(token, email) {
  const auth = params(token);
  expect(request("GET", "/status", null, auth), "status ok", r => r.status === 200 && r.json("status") === "ok");
  const me = request("GET", "/users/me", null, auth);
  profile.add(me.timings.duration);
  expect(me, "own courier profile", r => validProfile(r, email));
  const forbidden = request("GET", "/users", null, params(token, 403));
  denied.add(forbidden.timings.duration);
  expect(forbidden, "admin-only 403", r => r.status === 403);
  const map = request("GET", mapPath, null, auth);
  availability.add(map.timings.duration);
  expect(map, "valid availability without personal data", validMap);
  completed.add(1);
}

export function returningCourierFlow({ user }) {
  try {
    if (!session) session = login(user, authentication);
    flow(session, user.email);
  } finally { sleep(1); }
}

export function newRegistrationFlow({ run }) {
  try {
    const user = credentials(run, `new-${__VU}-${__ITER}`);
    register(user, registration);
    accounts.add(1);
    flow(login(user, authentication), user.email);
  } finally { sleep(1); }
}
