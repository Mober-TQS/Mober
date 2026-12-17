import { check, sleep } from "k6";
import { Trend, Counter } from "k6/metrics";
import { credentials, expect, local, login, mapPath, params, register, request, validMap } from "./api.js";

const delay = new Trend("slo08_map_delay", true);
const matched = new Counter("telemetry_matches");
export const options = {
  vus: 1, iterations: 1,
  thresholds: { telemetry_matches: ["count==1"], slo08_map_delay: ["max<5000"], checks: ["rate==1"] },
};

if (!local || !__ENV.SAMPLE) throw new Error("Executar através de telemetry.py em ambiente local");

export function setup() {
  const user = credentials(Date.now(), "telemetry");
  register(user);
  return login(user);
}

export default function (token) {
  const { time, bike, hub, battery } = JSON.parse(__ENV.SAMPLE);
  const start = Date.parse(time);
  while (Date.now() - start >= 0 && Date.now() - start < 5000) {
    const map = request("GET", mapPath, null, params(token));
    expect(map, "valid map", validMap);
    if (map.json().some(h => h.identifier === hub && h.bikes.some(b => b.fleetId === bike && b.battery === battery))) {
      delay.add(Date.now() - start);
      matched.add(1);
      return;
    }
    sleep(0.2);
  }
  check(null, { "telemetry visible within 5s": () => false });
}
