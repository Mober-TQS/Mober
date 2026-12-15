package pt.ua.tqs.mober.fleet;

import java.time.Instant;
import java.util.Set;

/**
 * O que a bicicleta diz sobre as suas avarias, num evento ou na telemetria.
 *
 * @param code avaria ativa; {@code null} se não houver nenhuma
 * @param critical se a bicicleta não pode continuar a ser usada, nem até ao fim da viagem
 */
public record VehicleFault(String fleetId, String code, boolean critical, Instant timestamp, java.util.UUID faultId) {

	public VehicleFault(String fleetId, String code, boolean critical, Instant timestamp) {
		this(fleetId, code, critical, timestamp, null);
	}

	/** Só os eventos trazem a gravidade. Na telemetria vale esta lista; um código desconhecido conta como aviso. */
	private static final Set<String> CRITICAL_CODES = Set.of("BATTERY_OVERHEAT");

	public static VehicleFault in(TelemetryReading reading) {
		String code = reading.faultCode();
		return new VehicleFault(reading.fleetId(), code, code != null && CRITICAL_CODES.contains(code),
				reading.timestamp(), reading.faultId());
	}
}
