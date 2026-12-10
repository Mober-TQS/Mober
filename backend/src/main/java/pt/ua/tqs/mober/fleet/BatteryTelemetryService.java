package pt.ua.tqs.mober.fleet;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Atualiza apenas a bateria de uma bicicleta pertencente a um período de utilização aberto. */
@Service
class BatteryTelemetryService {
    private final BicycleRepository bicycles;
    private final UsagePeriodRepository periods;
    private final Clock clock;

    BatteryTelemetryService(BicycleRepository bicycles, UsagePeriodRepository periods, Clock clock) {
        this.bicycles = bicycles;
        this.periods = periods;
        this.clock = clock;
    }

    @Transactional
    void record(String vehicleId, BigDecimal percent, Instant observedAt) {
        if (percent == null || percent.compareTo(BigDecimal.ZERO) < 0 || percent.compareTo(BigDecimal.valueOf(100)) > 0
                || observedAt == null || observedAt.isAfter(clock.instant().plus(Duration.ofSeconds(5)))) return;
        bicycles.findByFleetIdForUpdate(vehicleId).ifPresent(bicycle -> {
            if (bicycle.getStatus() != BicycleStatus.EM_USO) return;
            var period = periods.findByActiveBicycleId(bicycle.getId());
            if (period.isEmpty() || observedAt.isBefore(period.get().getStartedAt())) return;
            Instant previous = bicycle.getBatteryUpdatedAt();
            if (previous != null && !observedAt.isAfter(previous)) return;
            bicycle.setBatteryPercent(percent.setScale(2, RoundingMode.HALF_UP));
            bicycle.setBatteryUpdatedAt(observedAt);
        });
    }
}
