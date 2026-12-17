import http from "k6/http";
import { check, fail } from "k6";
import { Rate } from "k6/metrics";

export const base = (__ENV.BASE_URL || "http://localhost:8080").replace(/\/$/, "");
export const local = /^http:\/\/(localhost|127\.0\.0\.1|host\.docker\.internal)(:\d+)?$/.test(base);
if (!local && !/^http:\/\/(deti-tqs-16\.ua\.pt|192\.168\.160\.40):8081$/.test(base)) {
  throw new Error("Destino fora da lista de ambientes locais e staging");
}
export const mapPath = "/hubs/availability?latitude=40.6405&longitude=-8.6538";
export const errors = new Rate("slo03_server_5xx_rate");

export function params(token, ...statuses) {
  return {
    headers: { "Content-Type": "application/json", ...(token && { Authorization: `Bearer ${token}` }) },
    redirects: 0,
    timeout: "10s",
    ...(statuses.length && { responseCallback: http.expectedStatuses(...statuses) }),
  };
}

export function request(method, path, body, options) {
  const res = http.request(method, base + "/api" + path, body == null ? null : JSON.stringify(body), options);
  errors.add(res.status >= 500);
  return res;
}

export function expect(res, name, test, critical) {
  const ok = check(res, { [name]: r => {
    try { return Boolean(test(r)); } catch { return false; }
  } });
  // O orçamento de erros do pico não permite respostas 200 com dados incorretos.
  if (critical && res.status === 200) critical.add(ok);
  if (!ok) fail(`${name} (HTTP ${res.status})`);
}

export function credentials(run, suffix) {
  return { email: `k6-${run}-${suffix}@mober.test`, password: crypto.randomUUID() };
}

export function register(user, trend) {
  const res = request("POST", "/auth/register", { name: "K6 Courier", ...user }, params());
  if (trend) trend.add(res.timings.duration);
  expect(res, "register 201", r => r.status === 201);
}

export function login(user, trend) {
  const res = request("POST", "/auth/login", user, params());
  if (trend) trend.add(res.timings.duration);
  expect(res, "login 200 + JWT", r => r.status === 200 && typeof r.json("token") === "string" && r.json("token").length > 0);
  return res.json("token");
}

export function validProfile(res, email) {
  if (res.status !== 200) return false;
  const me = res.json();
  return me.email === email && me.role === "COURIER" && !("passwordHash" in me);
}

const hubKeys = ["identifier", "name", "latitude", "longitude", "availableCount", "bikes", "freeSlots", "distanceKm"];
export function validMap(res) {
  if (res.status !== 200) return false;
  const hubs = res.json();
  return Array.isArray(hubs) && hubs.every(h =>
    Object.keys(h).every(k => hubKeys.includes(k)) && h.identifier && h.name &&
    Number.isFinite(h.latitude) && Number.isFinite(h.longitude) && Number.isFinite(h.distanceKm) &&
    Number.isInteger(h.freeSlots) && h.freeSlots >= 0 &&
    Array.isArray(h.bikes) && h.availableCount === h.bikes.length &&
    h.bikes.every(b => Object.keys(b).every(k => ["fleetId", "battery"].includes(k)) &&
      b.fleetId && Number.isFinite(b.battery) && b.battery >= 75 && b.battery <= 100));
}
