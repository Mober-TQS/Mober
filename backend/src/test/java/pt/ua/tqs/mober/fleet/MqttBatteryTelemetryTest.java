package pt.ua.tqs.mober.fleet;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import static org.mockito.Mockito.*;

class MqttBatteryTelemetryTest {
    @Test
    void acceptsMatchingValidTelemetryAndRejectsMismatchedOrMalformedMessages() {
        var service = mock(BatteryTelemetryService.class);
        var mqtt = new MqttBatteryTelemetry(service, JsonMapper.builder().build(), "localhost", 1883, "fleet-1", false);
        String payload = """
                {"schemaVersion":"1.0.0","messageId":"7d9f2c4e-3b1a-4e55-9a60-0c1f8f6b1a01",
                 "type":"telemetry","timestamp":"2026-01-01T10:00:00Z","fleetId":"fleet-1",
                 "vehicleId":"bike-1","data":{"batteryPercent":15.5}}
                """;
        byte[] bytes = payload.getBytes(StandardCharsets.UTF_8);
        mqtt.receive("fleet/fleet-1/vehicles/bike-1/telemetry", bytes);
        mqtt.receive("fleet/fleet-1/vehicles/bike-2/telemetry", bytes);
        mqtt.receive("fleet/fleet-1/vehicles/bike-1/telemetry", "{".getBytes(StandardCharsets.UTF_8));
        mqtt.receive("fleet/fleet-1/vehicles/bike-1/telemetry", payload.replace("15.5", "\"15\"").getBytes(StandardCharsets.UTF_8));
        verify(service, times(1)).record("bike-1", new BigDecimal("15.5"), Instant.parse("2026-01-01T10:00:00Z"));
    }
}
