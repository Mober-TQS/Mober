import { sleep } from "k6";
import { Counter, Trend } from "k6/metrics";
import { expect, local, params, request } from "./api.js";
import { keyed, raceThresholds, reservationRace } from "./reservation.js";

if (!local || !__ENV.TEST_BIKE || !__ENV.FULL_HUB) throw new Error("Usar uma stack local com TEST_BIKE e FULL_HUB");
const returns = new Trend("slo06_return_duration", true);
const finished = new Counter("rides_finished");
export const options = {
  vus: 1, iterations: 1,
  thresholds: {
    ...raceThresholds, checks: ["rate==1"], http_req_failed: ["rate==0"],
    rides_finished: ["count==1"], slo06_return_duration: ["max<=350"],
  },
};

export default function () {
  const run = Date.now();
  const { token, origin, bike } = reservationRace(run);
  const auth = params(token);
  const pickup = request("POST", "/rides", null, auth);
  expect(pickup, "pickup accepted", r => r.status === 201 || (r.status === 202 && r.json("requestId")));
  if (pickup.status === 202) {
    const path = "/rides/pickups/" + pickup.json("requestId");
    let result = pickup;
    for (let i = 0; i < 20 && result.status === 202; i++) {
      sleep(0.5);
      result = request("GET", path, null, auth);
    }
    expect(result, "pickup confirmed by simulator", r => r.status === 200 && r.json("outcome") === "STARTED");
  }
  const active = request("GET", "/rides/me/active", null, auth);
  expect(active, "active ride for winner", r => r.status === 200 && r.json("id") && r.json("bicycleFleetId") === bike);
  const endpoint = "/rides/me/return";
  const rejected = request("POST", endpoint, { hubId: __ENV.FULL_HUB }, params(token, 409));
  expect(rejected, "full hub rejected", r => r.status === 409 && r.json("code") === "HUB_FULL");
  const options = keyed(token, `k6-${run}-return`);
  const summary = request("POST", endpoint, { hubId: origin }, options);
  returns.add(summary.timings.duration);
  expect(summary, "return settled", r => r.status === 200 && r.json("usageId") === active.json("id") &&
    r.json("paymentStatus") === "SUCCEEDED" && r.json("depositStatus") === "RELEASED");
  const { usageId, chargedAmount, refundedAmount } = summary.json();
  expect(request("POST", endpoint, { hubId: origin }, options), "same settlement on retry", r =>
    r.status === 200 && r.json("usageId") === usageId && r.json("chargedAmount") === chargedAmount &&
    r.json("refundedAmount") === refundedAmount);
  expect(request("GET", "/payments/me", null, auth), "no duplicate settlement", r => {
    const rows = r.json();
    function matches(type, amount) {
      const entries = rows.filter(p => p.type === type && p.usageId === usageId);
      if (amount === 0) return entries.length === 0;
      return entries.length === 1 && entries[0].status === "SUCCEEDED" && entries[0].amount === amount;
    }
    return r.status === 200 && matches("RIDE_CHARGE", chargedAmount) &&
      matches("RESERVATION_REFUND", refundedAmount) && rows.filter(p => p.type === "DEPOSIT_RELEASE").length === 1;
  });
  expect(request("GET", "/rides/me/active", null, auth), "ride closed", r => r.status === 204);
  finished.add(1);
}
