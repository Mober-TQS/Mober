import { local } from "./api.js";
import { options as normal } from "./slo-load.js";
export { setup, returningCourierFlow, newRegistrationFlow } from "./slo-load.js";

// Um processo por patamar para não diluir falhas com amostras de cargas menores.
const total = Number(__ENV.STEP_VUS);
if (!local || ![25, 50, 100, 150].includes(total) || __ENV.TEST_RESERVATIONS === "true") {
  throw new Error("Usar stress progressivo local sem reservas com 25, 50, 100 ou 150 VUs");
}

function stage(exec, target) {
  return {
    executor: "ramping-vus", exec, startVUs: 0,
    stages: [
      { duration: total === 25 ? "15s" : "5s", target },
      { duration: total === 25 ? "45s" : "25s", target },
    ],
  };
}

export const options = {
  thresholds: normal.thresholds,
  scenarios: {
    returning_couriers: stage("returningCourierFlow", total * 4 / 5),
    new_registrations: stage("newRegistrationFlow", total / 5),
  },
};
