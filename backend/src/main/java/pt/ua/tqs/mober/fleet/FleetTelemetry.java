package pt.ua.tqs.mober.fleet;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Duration;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;


@Service
public class FleetTelemetry {

	/** Folga para relógios desacertados. Além disto, uma leitura "do futuro" faria ignorar todas as reais seguintes. */
	private static final Duration MAX_CLOCK_SKEW = Duration.ofMinutes(1);
	private static final double EARTH_RADIUS_KM = 6371.0;

	private final BicycleRepository bicycles;
	private final UsagePeriodRepository usagePeriods;
	private final Clock clock;
	private final TelemetryReceiptRepository receipts;

	FleetTelemetry(
			BicycleRepository bicycles,
			UsagePeriodRepository usagePeriods,
			Clock clock,
			TelemetryReceiptRepository receipts) {
		this.bicycles = bicycles;
		this.usagePeriods = usagePeriods;
		this.clock = clock;
		this.receipts = receipts;
	}


	@Transactional
	public boolean record(TelemetryReading reading) {
		Bicycle bicycle = bicycles.findByFleetIdForUpdate(reading.fleetId()).orElse(null);
		if (bicycle == null || reading.timestamp().isAfter(clock.instant().plus(MAX_CLOCK_SKEW))) {
			return false;
		}
		// O bloqueio da bicicleta serializa a verificação e o registo da entrega.
		TelemetryReceipt.Key receiptKey = reading.messageId() == null ? null
				: new TelemetryReceipt.Key(bicycle.getId(), reading.messageId());
		if (receiptKey != null && receipts.existsById(receiptKey)) {
			return false;
		}

		boolean batteryUpdated = false;
		if (bicycle.getBatteryUpdatedAt() == null || reading.timestamp().isAfter(bicycle.getBatteryUpdatedAt())) {
			bicycle.setBatteryPercent(reading.batteryPercent());
			bicycle.setBatteryUpdatedAt(reading.timestamp());
			batteryUpdated = true;
		}

		boolean positionUpdated = updatePositionAndDistance(bicycle, reading);
		if ((batteryUpdated || positionUpdated) && receiptKey != null) {
			receipts.save(new TelemetryReceipt(receiptKey));
		}
		return batteryUpdated || positionUpdated;
	}

	private boolean updatePositionAndDistance(Bicycle bicycle, TelemetryReading reading) {
		if (reading.lat() == null || reading.lon() == null) {
			return false;
		}
		UsagePeriod activePeriod = usagePeriods.findByActiveBicycleIdForUpdate(bicycle.getId()).orElse(null);
		if (activePeriod == null || activePeriod.getEndedAt() != null) {
			return false;
		}
		if (reading.timestamp().isBefore(activePeriod.getStartedAt())) {
			return false;
		}
		if (bicycle.getLastPositionAt() != null && !reading.timestamp().isAfter(bicycle.getLastPositionAt())) {
			return false;
		}
		if (bicycle.getLastLat() != null && bicycle.getLastLon() != null) {
			BigDecimal deltaKm = haversineKm(
					bicycle.getLastLat(), bicycle.getLastLon(),
					reading.lat(), reading.lon());
			activePeriod.addDistanceKm(deltaKm);
		}
		bicycle.recordPosition(reading.lat(), reading.lon(), reading.timestamp());
		return true;
	}

	static BigDecimal haversineKm(double lat1, double lon1, double lat2, double lon2) {
		double dLat = Math.toRadians(lat2 - lat1);
		double dLon = Math.toRadians(lon2 - lon1);
		double rLat1 = Math.toRadians(lat1);
		double rLat2 = Math.toRadians(lat2);
		double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
				+ Math.cos(rLat1) * Math.cos(rLat2) * Math.sin(dLon / 2) * Math.sin(dLon / 2);
		double c = 2 * Math.atan2(Math.sqrt(a), Math.sqrt(Math.max(0.0, 1 - a)));
		return BigDecimal.valueOf(EARTH_RADIUS_KM * c).setScale(4, RoundingMode.HALF_UP);
	}
}
