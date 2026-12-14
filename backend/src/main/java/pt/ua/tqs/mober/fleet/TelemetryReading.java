package pt.ua.tqs.mober.fleet;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record TelemetryReading(
		String fleetId,
		BigDecimal batteryPercent,
		Instant timestamp,
		UUID messageId,
		Double lat,
		Double lon) {

	public TelemetryReading(String fleetId, BigDecimal batteryPercent, Instant timestamp) {
		this(fleetId, batteryPercent, timestamp, UUID.randomUUID(), null, null);
	}

	public TelemetryReading(String fleetId, BigDecimal batteryPercent, Instant timestamp, UUID messageId) {
		this(fleetId, batteryPercent, timestamp, messageId, null, null);
	}
}
