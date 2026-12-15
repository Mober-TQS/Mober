package pt.ua.tqs.mober.fleet;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Uma leitura da bicicleta. Só a bateria e a hora são certas: o resto é {@code null} se a mensagem não o disser.
 *
 * @param hubId hub onde a bicicleta diz estar; {@code null} se estiver fora de um hub
 * @param chargingEnabled se carrega quando está parada num hub (contrato 1.1.0)
 * @param faultCode avaria ativa
 */
public record TelemetryReading(
		String fleetId,
		BigDecimal batteryPercent,
		Instant timestamp,
		UUID messageId,
		Double lat,
		Double lon,
		Bicycle.LockState lockState,
		String hubId,
		Boolean chargingEnabled,
		String faultCode,
		UUID faultId,
		long batteryVersion) {

	public TelemetryReading(String fleetId, BigDecimal batteryPercent, Instant timestamp, UUID messageId,
			Double lat, Double lon, Bicycle.LockState lockState, String hubId, Boolean chargingEnabled,
			String faultCode, UUID faultId) {
		this(fleetId, batteryPercent, timestamp, messageId, lat, lon, lockState, hubId, chargingEnabled, faultCode,
				faultId, 0);
	}

	public TelemetryReading(String fleetId, BigDecimal batteryPercent, Instant timestamp, UUID messageId,
			Double lat, Double lon, Bicycle.LockState lockState, String hubId, Boolean chargingEnabled, String faultCode) {
		this(fleetId, batteryPercent, timestamp, messageId, lat, lon, lockState, hubId, chargingEnabled, faultCode, null);
	}

	public TelemetryReading(String fleetId, BigDecimal batteryPercent, Instant timestamp, UUID messageId,
			Double lat, Double lon, Bicycle.LockState lockState) {
		this(fleetId, batteryPercent, timestamp, messageId, lat, lon, lockState, null, null, null);
	}

	public TelemetryReading(String fleetId, BigDecimal batteryPercent, Instant timestamp) {
		this(fleetId, batteryPercent, timestamp, UUID.randomUUID(), null, null, null);
	}

	public TelemetryReading(String fleetId, BigDecimal batteryPercent, Instant timestamp, UUID messageId) {
		this(fleetId, batteryPercent, timestamp, messageId, null, null, null);
	}

	public TelemetryReading(String fleetId, BigDecimal batteryPercent, Instant timestamp, UUID messageId,
			Double lat, Double lon) {
		this(fleetId, batteryPercent, timestamp, messageId, lat, lon, null);
	}

	public TelemetryReading(String fleetId, BigDecimal batteryPercent, Instant timestamp, UUID messageId,
			Bicycle.LockState lockState) {
		this(fleetId, batteryPercent, timestamp, messageId, null, null, lockState);
	}
}
