package pt.ua.tqs.mober.fleet;

import java.math.RoundingMode;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;


@Service
public class FleetTelemetry {

	private final BicycleRepository bicycles;

	FleetTelemetry(BicycleRepository bicycles) {
		this.bicycles = bicycles;
	}


	@Transactional
	public boolean record(TelemetryReading reading) {
		Bicycle bicycle = bicycles.findByFleetIdForUpdate(reading.fleetId()).orElse(null);
		if (bicycle == null) {
			return false;
		}
		if (bicycle.getBatteryUpdatedAt() != null && !reading.timestamp().isAfter(bicycle.getBatteryUpdatedAt())) {
			return false;
		}
		bicycle.setBatteryPercent(reading.batteryPercent().setScale(2, RoundingMode.HALF_UP));
		bicycle.setBatteryUpdatedAt(reading.timestamp());
		return true;
	}
}
