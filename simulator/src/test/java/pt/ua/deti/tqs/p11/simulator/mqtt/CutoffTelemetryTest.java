package pt.ua.deti.tqs.p11.simulator.mqtt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import pt.ua.deti.tqs.p11.simulator.config.HubConfig;
import pt.ua.deti.tqs.p11.simulator.config.ScenarioConfig;
import pt.ua.deti.tqs.p11.simulator.config.SimulationParams;
import pt.ua.deti.tqs.p11.simulator.config.VehicleConfig;
import pt.ua.deti.tqs.p11.simulator.config.VehicleType;
import pt.ua.deti.tqs.p11.simulator.contract.ContractSchemas;
import pt.ua.deti.tqs.p11.simulator.contract.TelemetryMessageMapper;
import pt.ua.deti.tqs.p11.simulator.engine.SimulationEngine;
import pt.ua.deti.tqs.p11.simulator.telemetry.Position;
import pt.ua.deti.tqs.p11.simulator.telemetry.TelemetryPublisher;
import tools.jackson.databind.json.JsonMapper;

/** SCRUM-114 AC3: exercise the same ride with a local capture and with Mosquitto. */
class CutoffTelemetryTest {
  static final String FLEET = "fleet-01";
  static final String BIKE = "bike-0114";
  static final JsonMapper JSON = JsonMapper.builder().build();
  static final List<Double> EXPECTED = List.of(6.0, 5.0, 4.9, 4.8);

  @Test
  void movingBikePreservesPositionAndContractAfterTractionCutoff() throws Exception {
    var mapper = new TelemetryMessageMapper(JSON, Clock.systemUTC());
    List<String> payloads = new ArrayList<>();
    rideThroughCutoff(reading -> {
      payloads.add(mapper.toJson(reading));
      return CompletableFuture.completedFuture(null);
    });
    assertContinuousTelemetry(payloads);
  }

  static void rideThroughCutoff(TelemetryPublisher publisher) throws Exception {
    var scenario =
        new ScenarioConfig(
            FLEET,
            new SimulationParams(10, 7, 0, 6, 0, 0, 15),
            List.of(
                new HubConfig("origin", "Origin", new Position(40.6443, -8.6455)),
                new HubConfig("destination", "Destination", new Position(40.6304, -8.6577))),
            List.of(new VehicleConfig(BIKE, VehicleType.E_BIKE, "origin", 6)));
    List<CompletableFuture<Void>> deliveries = new ArrayList<>();
    var engine =
        new SimulationEngine(
            scenario,
            reading -> {
              var delivery = publisher.publish(reading);
              deliveries.add(delivery);
              return delivery;
            },
            new Random(scenario.simulation().seed()));
    engine.unlock(BIKE);
    for (int i = 0; i < EXPECTED.size(); i++) {
      engine.tick();
      assertThat(deliveries).hasSize(i + 1);
      deliveries.get(i).get(10, TimeUnit.SECONDS);
    }
  }

  static void assertContinuousTelemetry(List<String> payloads) {
    assertThat(payloads).hasSameSizeAs(EXPECTED);
    List<String> ids = new ArrayList<>();
    List<Position> positions = new ArrayList<>();
    for (int i = 0; i < payloads.size(); i++) {
      String payload = payloads.get(i);
      assertThat(ContractSchemas.validateTelemetry(payload)).isEmpty();
      var message = JSON.readTree(payload);
      assertThat(message.path("fleetId").asString()).isEqualTo(FLEET);
      assertThat(message.path("vehicleId").asString()).isEqualTo(BIKE);
      ids.add(message.path("messageId").asString());
      var data = message.path("data");
      assertThat(data.path("batteryPercent").asDouble()).isCloseTo(EXPECTED.get(i), within(1e-9));
      assertThat(data.path("lockState").asString()).isEqualTo("unlocked");
      assertThat(data.path("hubId").isNull()).isTrue();
      var gps = data.path("position");
      assertThat(gps.isObject()).isTrue();
      positions.add(new Position(gps.path("lat").asDouble(), gps.path("lon").asDouble()));
    }
    assertThat(ids).doesNotHaveDuplicates();
    assertThat(positions).doesNotHaveDuplicates();
  }
}
