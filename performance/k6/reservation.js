import http from "k6/http";
import { Counter, Trend } from "k6/metrics";
import { base, credentials, errors, expect, local, login, mapPath, params, register, request, validMap } from "./api.js";

const created = new Counter("reservations_created");
const duration = new Trend("slo05_reservation_duration", true);
const replay = new Trend("reservation_replay_duration", true);
export const raceThresholds = {
  reservations_created: ["count==1"],
  slo05_reservation_duration: ["max<=500"],
  reservation_replay_duration: ["max<=1200"],
};

export function keyed(token, key, ...statuses) {
  const options = params(token, ...statuses);
  options.headers["Idempotency-Key"] = key;
  return options;
}

export function reservationRace(run) {
  const bike = __ENV.TEST_BIKE;
  if (!local || !bike) throw new Error("Reservas exigem ambiente local e TEST_BIKE dedicada");
  const players = [0, 1].map(i => {
    const user = credentials(run, `race-${i}`);
    register(user);
    return { token: login(user), key: `k6-${run}-fee-${i}` };
  });
  const map = request("GET", mapPath, null, params(players[0].token));
  expect(map, "dedicated bike available", r => validMap(r) &&
    r.json().some(h => h.bikes.some(b => b.fleetId === bike)));
  const origin = map.json().find(h => h.bikes.some(b => b.fleetId === bike)).identifier;
  const body = { bicycleFleetId: bike };
  const results = http.batch(players.map(p => [
    "POST", base + "/api/reservations", JSON.stringify(body), keyed(p.token, p.key, 201, 409),
  ]));
  for (const r of results) errors.add(r.status >= 500);
  const winner = results.findIndex(r => r.status === 201);
  expect(results[0], "exactly one reservation created", () =>
    results.filter(r => r.status === 201).length === 1);
  const won = results[winner];
  const { token, key } = players[winner];
  const loser = players[1 - winner].token;
  expect(won, "reservation matches bike", r => r.json("id") && r.json("bicycleFleetId") === bike && r.json("status") === "ATIVA");
  created.add(1);
  duration.add(won.timings.duration);
  expect(results[1 - winner], "race lost to reserved bike", r =>
    r.status === 409 && r.json("code") === "BICYCLE_NOT_ELIGIBLE");
  const id = won.json("id");
  const repeated = request("POST", "/reservations", body, keyed(token, key));
  replay.add(repeated.timings.duration);
  expect(repeated, "same key returns same reservation", r => r.status === 201 && r.json("id") === id);
  expect(request("POST", "/reservations", body, keyed(loser, key, 409)), "key belongs to winner",
    r => r.status === 409 && r.json("code") === "IDEMPOTENCY_KEY_CONFLICT");
  expect(request("GET", "/reservations/me/active", null, params(loser)), "no reservation for loser", r => r.status === 204);
  expect(request("GET", "/reservations/me/active", null, params(token)), "only winner has reservation",
    r => r.status === 200 && r.json("id") === id);
  expect(request("GET", "/payments/me", null, params(token)), "single fee and deposit", r => {
    const rows = r.json();
    const fees = rows.filter(p => p.type === "RESERVATION_FEE");
    return r.status === 200 && fees.length === 1 && fees[0].reservationId === id &&
      fees[0].status === "SUCCEEDED" && rows.filter(p => p.type === "DEPOSIT_HOLD").length === 1;
  });
  expect(request("GET", "/payments/me", null, params(loser)), "no charge for loser",
    r => r.status === 200 && r.json().length === 0);
  return { token, origin, bike };
}
