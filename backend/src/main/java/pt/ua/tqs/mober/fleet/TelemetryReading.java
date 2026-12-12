package pt.ua.tqs.mober.fleet;

import java.math.BigDecimal;
import java.time.Instant;


public record TelemetryReading(String fleetId, BigDecimal batteryPercent, Instant timestamp) {
}
