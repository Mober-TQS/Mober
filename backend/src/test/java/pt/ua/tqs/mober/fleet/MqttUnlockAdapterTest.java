package pt.ua.tqs.mober.fleet;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.assertThat;

class MqttUnlockAdapterTest {
    private final UUID id = UUID.fromString("e5b2a9c1-0d3f-4a8e-8b77-1c2d3e4f5a04");
    private final MqttUnlockAdapter adapter = new MqttUnlockAdapter("localhost", 1883, "fleet-01",
            Duration.ofMillis(100), Clock.systemUTC(), JsonMapper.builder().build());

    private byte[] message(String status, String reason) {
        return message("unlock", status, reason);
    }

    private byte[] message(String command, String status, String reason) {
        return ("""
                {"schemaVersion":"1.0.0","messageId":"c3a1f8d0-6a24-4f67-b1d2-9e3e4a5b6c03","timestamp":"2026-01-01T10:00:00Z","type":"response","fleetId":"fleet-01","vehicleId":"bike-1",
                 "data":{"commandId":"%s","command":"%s","status":"%s","reason":%s}}
                """.formatted(id, command, status, reason)).getBytes(StandardCharsets.UTF_8);
    }

    @Test
    void acceptsOnlyCorrelatedValidResponses() {
        String topic = "fleet/fleet-01/vehicles/bike-1/responses";
        assertThat(adapter.parseResponse(topic, message("COMPLETED", "null"), "bike-1", id).status())
                .isEqualTo(MqttUnlockAdapter.Status.COMPLETED);
        assertThat(adapter.parseResponse(topic, message("REJECTED", "\"EXPIRED\""), "bike-1", id).reason())
                .isEqualTo("EXPIRED");
        assertThat(adapter.parseResponse(topic, message("FAILED", "\"FAULT\""), "bike-1", id).status())
                .isEqualTo(MqttUnlockAdapter.Status.FAILED);
        assertThat(adapter.parseResponse(topic, message("UNKNOWN", "null"), "bike-1", id)).isNull();
        assertThat(adapter.parseResponse(topic, message("COMPLETED", "null"), "bike-1", UUID.randomUUID())).isNull();
        assertThat(adapter.parseResponse(topic, message("COMPLETED", "null"), "bike-2", id)).isNull();
        assertThat(adapter.parseResponse(topic, "{invalid".getBytes(StandardCharsets.UTF_8), "bike-1", id)).isNull();
    }

    @Test
    void unavailableBrokerCannotConfirmUnlock() {
        var unavailable = new MqttUnlockAdapter("127.0.0.1", 1, "fleet-01", Duration.ofMillis(150),
                Clock.systemUTC(), JsonMapper.builder().build());
        assertThat(unavailable.unlock("bike-1", id).status()).isEqualTo(MqttUnlockAdapter.Status.UNKNOWN);
        assertThat(unavailable.lock("bike-1", id).status()).isEqualTo(MqttUnlockAdapter.Status.UNKNOWN);
    }

    @Test
    void correlatesLockResponsesSeparatelyFromUnlock() {
        String topic = "fleet/fleet-01/vehicles/bike-1/responses";
        assertThat(adapter.parseResponse(topic, message("lock", "COMPLETED", "null"), "bike-1", id, "lock").status())
                .isEqualTo(MqttUnlockAdapter.Status.COMPLETED);
        assertThat(adapter.parseResponse(topic, message("unlock", "COMPLETED", "null"), "bike-1", id, "lock"))
                .isNull();
        assertThat(adapter.parseResponse(topic, message("lock", "COMPLETED", "null"), "bike-1", id, "unlock"))
                .isNull();
    }
}
