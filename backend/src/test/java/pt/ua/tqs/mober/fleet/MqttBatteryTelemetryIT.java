package pt.ua.tqs.mober.fleet;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import com.hivemq.client.mqtt.mqtt5.Mqtt5Client;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.json.JsonMapper;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Verifica a subscrição e entrega de uma leitura retida através do broker real. */
class MqttBatteryTelemetryIT {
    @Test
    void receivesRetainedTelemetryFromBroker() throws Exception {
        try (var broker = new GenericContainer<>(DockerImageName.parse("eclipse-mosquitto:2.0.22"))
                .withCommand("mosquitto", "-c", "/mosquitto-no-auth.conf")
                .withExposedPorts(1883).waitingFor(Wait.forListeningPort())) {
            broker.start();
            var publisher = Mqtt5Client.builder().identifier("battery-publisher-" + UUID.randomUUID())
                    .serverHost(broker.getHost()).serverPort(broker.getMappedPort(1883)).buildBlocking();
            publisher.connect();
            String payload = """
                    {"schemaVersion":"1.0.0","messageId":"7d9f2c4e-3b1a-4e55-9a60-0c1f8f6b1a01",
                     "type":"telemetry","timestamp":"2026-01-01T10:00:00Z","fleetId":"fleet-1",
                     "vehicleId":"bike-1","data":{"batteryPercent":15.5}}
                    """;
            publisher.publishWith().topic("fleet/fleet-1/vehicles/bike-1/telemetry")
                    .retain(true).payload(payload.getBytes(StandardCharsets.UTF_8)).send();
            var service = mock(BatteryTelemetryService.class);
            var subscriber = new MqttBatteryTelemetry(service, JsonMapper.builder().build(), broker.getHost(),
                    broker.getMappedPort(1883), "fleet-1", true);
            try {
                subscriber.start();
                verify(service, timeout(TimeUnit.SECONDS.toMillis(15))).record(eq("bike-1"), any(), eq(Instant.parse("2026-01-01T10:00:00Z")));
            } finally {
                subscriber.stop();
                publisher.disconnect();
            }
        }
    }
    @Test
    void reconnectsWhenBrokerWasUnavailableOnStartup() throws Exception {
        int fixedPort;
        try (var socket = new java.net.ServerSocket(0)) { fixedPort = socket.getLocalPort(); }
        try (var broker = new FixedBroker(fixedPort).withCommand("mosquitto", "-c", "/mosquitto-no-auth.conf")
                .waitingFor(Wait.forListeningPort())) {
            broker.start();
            String host = broker.getHost();
            int port = broker.getMappedPort(1883);
            broker.getDockerClient().stopContainerCmd(broker.getContainerId()).withTimeout(1).exec();
            var service = mock(BatteryTelemetryService.class);
            var subscriber = new MqttBatteryTelemetry(service, JsonMapper.builder().build(), host, port, "fleet-1", true);
            try {
                subscriber.start();
                Thread.sleep(1500);
                broker.getDockerClient().startContainerCmd(broker.getContainerId()).exec();
                var publisher = Mqtt5Client.builder().identifier("battery-reconnect-" + UUID.randomUUID())
                        .serverHost(host).serverPort(port).automaticReconnectWithDefaultConfig().buildAsync();
                try {
                    publisher.connect().get(15, TimeUnit.SECONDS);
                    String payload = "{\"schemaVersion\":\"1.0.0\",\"messageId\":\"7d9f2c4e-3b1a-4e55-9a60-0c1f8f6b1a01\",\"type\":\"telemetry\",\"timestamp\":\"2026-01-01T10:00:00Z\",\"fleetId\":\"fleet-1\",\"vehicleId\":\"bike-1\",\"data\":{\"batteryPercent\":15.5}}";
                    publisher.publishWith().topic("fleet/fleet-1/vehicles/bike-1/telemetry")
                            .retain(true).payload(payload.getBytes(StandardCharsets.UTF_8)).send().get(10, TimeUnit.SECONDS);
                    verify(service, timeout(TimeUnit.SECONDS.toMillis(20))).record(eq("bike-1"), any(), any());
                } finally { publisher.disconnect(); }
            } finally { subscriber.stop(); }
        }
    }

    private static class FixedBroker extends GenericContainer<FixedBroker> {
        FixedBroker(int port) {
            super(DockerImageName.parse("eclipse-mosquitto:2.0.22"));
            addFixedExposedPort(port, 1883);
        }
    }

}
