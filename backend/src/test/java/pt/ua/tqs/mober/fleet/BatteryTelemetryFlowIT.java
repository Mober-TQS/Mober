package pt.ua.tqs.mober.fleet;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import com.hivemq.client.mqtt.mqtt5.Mqtt5Client;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;
import pt.ua.tqs.mober.TestDatabaseConfig;
import pt.ua.tqs.mober.user.*;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

@SpringBootTest(properties = {"mober.telemetry.enabled=false", "mober.pickup.recovery-initial-delay-ms=3600000"})
@Import(TestDatabaseConfig.class)
class BatteryTelemetryFlowIT {
    @Autowired UserRepository users;
    @Autowired HubRepository hubs;
    @Autowired BicycleRepository bicycles;
    @Autowired UsageRepository rides;
    @Autowired UsagePeriodRepository periods;
    @Autowired BatteryTelemetryService service;
    @Autowired JsonMapper json;
    @Autowired JdbcTemplate jdbc;

    @Test
    void mqttReadingReachesDatabaseAndOlderReadingCannotOverwriteIt() throws Exception {
        User user = users.saveAndFlush(new User("Telemetry", "telemetry-flow@example.org", "hash", Role.COURIER));
        Hub hub = hubs.saveAndFlush(new Hub("telemetry-flow-hub", "Telemetry Flow Hub", BigDecimal.ZERO, BigDecimal.ZERO, 2));
        Bicycle bike = new Bicycle("telemetry-flow-bike", hub);
        bike.setStatus(BicycleStatus.EM_USO);
        bicycles.saveAndFlush(bike);
        Instant start = Instant.now().minusSeconds(10);
        Usage ride = rides.saveAndFlush(new Usage(user, start, java.time.Duration.ofHours(10)));
        periods.saveAndFlush(new UsagePeriod(ride, bike, null, hub, start));
        try (var broker = new GenericContainer<>(DockerImageName.parse("eclipse-mosquitto:2.0.22"))
                .withCommand("mosquitto", "-c", "/mosquitto-no-auth.conf")
                .withExposedPorts(1883).waitingFor(Wait.forListeningPort())) {
            broker.start();
            String host = broker.getHost();
            int port = broker.getMappedPort(1883);
            var subscriber = new MqttBatteryTelemetry(service, json, host, port, "test-fleet", true);
            var publisher = Mqtt5Client.builder().identifier("battery-flow-" + UUID.randomUUID())
                    .serverHost(host).serverPort(port).buildBlocking();
            try {
                publisher.connect();
                Instant now = Instant.now();
                // A mensagem retida é entregue mesmo que a subscrição ainda não tenha terminado.
                publisher.publishWith().topic("fleet/test-fleet/vehicles/telemetry-flow-bike/telemetry")
                        .retain(true).payload(payload(now, "15.5")).send();
                subscriber.start();
                await().atMost(15, TimeUnit.SECONDS).untilAsserted(() -> assertThat(battery()).isEqualByComparingTo("15.50"));
                publisher.publishWith().topic("fleet/test-fleet/vehicles/telemetry-flow-bike/telemetry")
                        .payload(payload(now.minusSeconds(1), "99")).send();
                // Verifica pela própria transação do consumidor que uma leitura antiga é ignorada.
                service.record("telemetry-flow-bike", new BigDecimal("99"), now.minusSeconds(1));
                assertThat(battery()).isEqualByComparingTo("15.50");
            } finally {
                subscriber.stop();
                publisher.disconnect();
            }
        } finally {
            jdbc.update("delete from usage_period where usage_id = ?", ride.getId());
            jdbc.update("delete from usage where id = ?", ride.getId());
            jdbc.update("delete from bicycle where fleet_id = ?", "telemetry-flow-bike");
            jdbc.update("delete from hub where identifier = ?", "telemetry-flow-hub");
            jdbc.update("delete from users where email = ?", "telemetry-flow@example.org");
        }
    }

    private BigDecimal battery() {
        return jdbc.queryForObject("select battery_percent from bicycle where fleet_id = ?", BigDecimal.class, "telemetry-flow-bike");
    }
    private byte[] payload(Instant timestamp, String battery) {
        return ("{\"schemaVersion\":\"1.0.0\",\"messageId\":\"" + UUID.randomUUID()
                + "\",\"type\":\"telemetry\",\"timestamp\":\"" + timestamp
                + "\",\"fleetId\":\"test-fleet\",\"vehicleId\":\"telemetry-flow-bike\",\"data\":{\"batteryPercent\":" + battery + "}}")
                .getBytes(StandardCharsets.UTF_8);
    }
}
