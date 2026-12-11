package pt.ua.tqs.mober.fleet;

import java.math.RoundingMode;
import java.time.Clock;
import java.time.Duration;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;


@Service
public class FleetTelemetry {

	/** Folga para relógios desacertados. Além disto, uma leitura "do futuro" faria ignorar todas as reais seguintes. */
	private static final Duration MAX_CLOCK_SKEW = Duration.ofMinutes(1);

	private final BicycleRepository bicycles;
	private final Clock clock;

	FleetTelemetry(BicycleRepository bicycles, Clock clock) {
		this.bicycles = bicycles;
		this.clock = clock;
	}


	@Transactional
	public boolean record(TelemetryReading reading) {
		Bicycle bicycle = bicycles.findByFleetIdForUpdate(reading.fleetId()).orElse(null);
		if (bicycle == null || reading.timestamp().isAfter(clock.instant().plus(MAX_CLOCK_SKEW))) {
			return false;
		}
		if (bicycle.getBatteryUpdatedAt() != null && !reading.timestamp().isAfter(bicycle.getBatteryUpdatedAt())) {
			return false;
		}
		// Arredonda para baixo: 74,999% não pode passar a 75% e tornar a bicicleta elegível
		bicycle.setBatteryPercent(reading.batteryPercent().setScale(2, RoundingMode.DOWN));
		bicycle.setBatteryUpdatedAt(reading.timestamp());
		return true;
	}
}
