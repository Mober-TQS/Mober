package pt.ua.tqs.mober.fleet;

import java.math.BigDecimal;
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
class RideController {
    enum BatteryStatus { FRESH, STALE, UNAVAILABLE }
    record RideView(Long id, Instant startedAt, String bicycleFleetId, BigDecimal batteryPercent,
                    Instant batteryUpdatedAt, BatteryStatus batteryStatus) { }
    private final RideRepository rides;
    private final RidePeriodRepository periods;
    private final Clock clock;
    private final Duration staleAfter;

    RideController(RideRepository rides, RidePeriodRepository periods, Clock clock,
            @Value("${mober.telemetry.stale-after:PT30S}") Duration staleAfter) {
        if (staleAfter.isNegative() || staleAfter.isZero()) throw new IllegalArgumentException("Prazo de telemetria inválido.");
        this.rides = rides;
        this.periods = periods;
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
            RidePeriod period = periods.findByActiveRideId(ride.getId()).orElse(null);
            Bicycle bike = period == null ? null : period.getBicycle();
            Instant measuredAt = bike == null ? null : bike.getBatteryUpdatedAt();
            boolean available = bike != null && bike.getBatteryPercent() != null && measuredAt != null
                    && !measuredAt.isBefore(period.getStartedAt());
            BatteryStatus status = !available ? BatteryStatus.UNAVAILABLE
                    : measuredAt.plus(staleAfter).isBefore(clock.instant()) ? BatteryStatus.STALE : BatteryStatus.FRESH;
            return ResponseEntity.ok(new RideView(ride.getId(), ride.getStartedAt(),
                    bike == null ? null : bike.getFleetId(), available ? bike.getBatteryPercent() : null,
                    available ? measuredAt : null, status));
        }).orElseGet(() -> ResponseEntity.noContent().build());
    }
}
