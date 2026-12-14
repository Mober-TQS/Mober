package pt.ua.tqs.mober.fleet;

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
	private final TelemetryReceiptRepository receipts;

	FleetTelemetry(BicycleRepository bicycles, Clock clock, TelemetryReceiptRepository receipts) {
		this.receipts = receipts;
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
		// O bloqueio da bicicleta serializa a verificação e o registo da entrega.
		var key = new TelemetryReceipt.Key(bicycle.getId(), reading.messageId());
		if (receipts.existsById(key)) {
			return false;
		}
		receipts.save(new TelemetryReceipt(key));
		bicycle.setBatteryPercent(reading.batteryPercent());
		bicycle.setBatteryUpdatedAt(reading.timestamp());
		if (reading.lockState() != null) {
			bicycle.setLockState(reading.lockState());
		}
		return true;
	}
}
