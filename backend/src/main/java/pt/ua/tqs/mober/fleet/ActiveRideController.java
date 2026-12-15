package pt.ua.tqs.mober.fleet;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.Clock;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import pt.ua.tqs.mober.OpenApiConfig;

@RestController
@RequestMapping("/api/rides")
class ActiveRideController {
    enum BatteryStatus { FRESH, STALE, UNAVAILABLE }
    record RideView(Long id, Instant startedAt, String bicycleFleetId, RideService.HubView hub, BigDecimal batteryPercent,
                    Instant batteryUpdatedAt, BatteryStatus batteryStatus, BatteryAlert batteryAlert,
                    BigDecimal distanceKm, BigDecimal estimatedCost, BigDecimal reservationFeeApplied,
                    String depositStatus, BigDecimal depositAmount, String lockState) { }
    private final UsageRepository rides;
    private final UsagePeriodRepository periods;
    private final DepositAuthorizationRepository deposits;
    private final Clock clock;
    private final Duration staleAfter;

    ActiveRideController(UsageRepository rides, UsagePeriodRepository periods,
            DepositAuthorizationRepository deposits, Clock clock,
            @Value("${mober.telemetry.stale-after:PT30S}") Duration staleAfter) {
        if (staleAfter.isNegative() || staleAfter.isZero()) throw new IllegalArgumentException("Prazo de telemetria inválido.");
        this.rides = rides;
        this.periods = periods;
        this.deposits = deposits;
        this.clock = clock;
        this.staleAfter = staleAfter;
    }

    @GetMapping("/me/active")
    @Transactional(readOnly = true)
    @Operation(summary = "Consultar a utilização ativa própria",
            description = "Devolve 204 sem utilização ativa. A bicicleta pode estar ausente entre períodos de utilização.",
            security = @SecurityRequirement(name = OpenApiConfig.BEARER_AUTH))
    ResponseEntity<RideView> active(@AuthenticationPrincipal Jwt jwt) {
        return rides.findByActiveUserId(Long.valueOf(jwt.getSubject())).map(ride -> {
            UsagePeriod period = periods.findByActiveUsageId(ride.getId()).orElse(null);
            Bicycle bike = period == null ? null : period.getBicycle();
            Instant measuredAt = bike == null ? null : bike.getBatteryUpdatedAt();
            boolean available = bike != null && bike.getBatteryPercent() != null && measuredAt != null
                    && !measuredAt.isBefore(period.getStartedAt());
            BatteryStatus status = !available ? BatteryStatus.UNAVAILABLE
                    : measuredAt.plus(staleAfter).isBefore(clock.instant()) ? BatteryStatus.STALE : BatteryStatus.FRESH;

            BigDecimal rawDistance = periods.findByUsageId(ride.getId()).stream()
                    .map(UsagePeriod::getDistanceKm)
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
            BigDecimal distanceKm = rawDistance.setScale(2, RoundingMode.HALF_UP);
            BigDecimal pricePerKm = ride.getPricePerKm() != null ? ride.getPricePerKm() : new BigDecimal("0.07");
            BigDecimal estimatedCost = rawDistance.multiply(pricePerKm).setScale(2, RoundingMode.HALF_UP);
            BigDecimal reservationFeeApplied = ride.getReservationFeePaid() != null
                    ? ride.getReservationFeePaid().setScale(2, RoundingMode.HALF_UP)
                    : BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);

            String depositStatus = "NONE";
            BigDecimal depositAmount = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
            if (ride.getDepositOperationKey() != null) {
                var dep = deposits.findReadOnlyByOperationKey(ride.getDepositOperationKey()).orElse(null);
                if (dep != null) {
                    depositStatus = dep.getStatus().name();
                    depositAmount = dep.getAmount().setScale(2, RoundingMode.HALF_UP);
                }
            }

            String lockState = bike == null ? null
                    : (bike.getLockState() == null ? Bicycle.LockState.UNKNOWN.name() : bike.getLockState().name());
            return ResponseEntity.ok(new RideView(ride.getId(), ride.getStartedAt(),
                    bike == null ? null : bike.getFleetId(),
                    period == null ? null : new RideService.HubView(period.getPickupHub().getIdentifier(), period.getPickupHub().getName()),
                    available ? bike.getBatteryPercent() : null,
                    available ? measuredAt : null, status, status == BatteryStatus.FRESH ? bike.batteryAlert() : null,
                    distanceKm, estimatedCost, reservationFeeApplied, depositStatus, depositAmount, lockState));
        }).orElseGet(() -> ResponseEntity.noContent().build());
    }
}
