import test from "node:test";
import assert from "node:assert/strict";
import { demoAvailability, distanceKm } from "./data.js";

test("demonstração mantém posto sem bicicletas e contagens coerentes", () => {
  const hubs = demoAvailability(null);

  assert.ok(
    hubs.some((hub) => hub.availableCount === 0 && hub.bikes.length === 0),
  );

  for (const hub of hubs) {
    assert.equal(hub.availableCount, hub.bikes.length);
  }
});

test("distância e ordenação usam a localização fornecida", () => {
  assert.equal(distanceKm(0, 0, 0, 0), 0);
  assert.ok(distanceKm(0, 0, 1, 0) > 111 && distanceKm(0, 0, 1, 0) < 112);

  const hubs = demoAvailability({ latitude: 40.6435, longitude: -8.6389 });

  assert.equal(hubs[0].name, "Estação de Aveiro");
  assert.ok(
    hubs.every(
      (hub, index) => !index || hub.distanceKm >= hubs[index - 1].distanceKm,
    ),
  );
});
