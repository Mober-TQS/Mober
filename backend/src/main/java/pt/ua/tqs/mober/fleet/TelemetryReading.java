package pt.ua.tqs.mober.fleet;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record TelemetryReading(String fleetId, BigDecimal batteryPercent, Instant timestamp, UUID messageId) {
	public TelemetryReading(String fleetId, BigDecimal batteryPercent, Instant timestamp) {
		this(fleetId, batteryPercent, timestamp, UUID.randomUUID());
	}
}
