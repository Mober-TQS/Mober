import test from "node:test";
import assert from "node:assert/strict";
import { availabilityUrl, requestLocation } from "../backend/src/main/resources/static/js/location.js";

test("pede coordenadas com limite de tempo e usa-as na consulta", async () => {
  let options;
  const result = await requestLocation({
    getCurrentPosition(success, failure, opts) {
      options = opts;
      success({ coords: { latitude: 40.63, longitude: -8.65 } });
    },
  });
  assert.deepEqual(result, {
    coords: { latitude: 40.63, longitude: -8.65 },
    reason: null,
  });
  assert.deepEqual(options, { timeout: 10000, maximumAge: 60000 });
  const url = new URL(availabilityUrl(result.coords), "http://localhost");
  assert.equal(url.searchParams.get("latitude"), "40.63");
  assert.equal(url.searchParams.get("longitude"), "-8.65");
});

test("trata recusa, falha, tempo esgotado e navegador sem geolocalização", async () => {
  for (const [code, reason] of [
    [1, "denied"],
    [2, "unavailable"],
    [3, "timeout"],
  ]) {
    const result = await requestLocation({
      getCurrentPosition(success, failure) {
        failure({ code });
      },
    });
    assert.deepEqual(result, { coords: null, reason });
    assert.equal(availabilityUrl(result.coords), "/api/hubs/availability");
  }
  assert.deepEqual(await requestLocation(null), {
    coords: null,
    reason: "unsupported",
  });
  assert.deepEqual(
    await requestLocation({
      getCurrentPosition() {
        throw new Error("unavailable");
      },
    }),
    { coords: null, reason: "unavailable" },
  );
});

test("não usa coordenadas inválidas", async () => {
  const result = await requestLocation({
    getCurrentPosition(success) {
      success({ coords: { latitude: NaN, longitude: 0 } });
    },
  });
  assert.deepEqual(result, { coords: null, reason: "unavailable" });
});
