package pt.ua.tqs.mober.fleet;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pt.ua.tqs.mober.user.User;
import pt.ua.tqs.mober.user.UserRepository;

/** Conclusão local atómica depois do desbloqueio confirmado. */
@Service
class PickupCompletionService {
    private final org.springframework.context.ApplicationEventPublisher events;

    private final UserRepository users;
    private final BicycleRepository bicycles;
    private final PickupAttemptRepository attempts;
    private final ReservationRepository reservations;
    private final DepositAuthorizationRepository deposits;
    private final UsageRepository rides;
    private final UsagePeriodRepository periods;
    private final Clock clock;
    private final UsageProperties usageProperties;
    private final BigDecimal lateFee;

    PickupCompletionService(UserRepository users, BicycleRepository bicycles, PickupAttemptRepository attempts,
            ReservationRepository reservations, DepositAuthorizationRepository deposits, UsageRepository rides,
            UsagePeriodRepository periods, Clock clock, UsageProperties usageProperties,
            @Value("${mober.pricing.late-fee-per-hour:2.00}") BigDecimal lateFee,
            org.springframework.context.ApplicationEventPublisher events) {
        this.events = events;
        if (lateFee.signum() < 0 || lateFee.scale() > 2) {
            throw new IllegalArgumentException("Tarifas inválidas.");
        }
        this.users = users; this.bicycles = bicycles; this.attempts = attempts;
        this.reservations = reservations; this.deposits = deposits; this.rides = rides;
        this.periods = periods; this.clock = clock; this.usageProperties = usageProperties; this.lateFee = lateFee;
    }

    @Transactional
    Long complete(UUID key, Long userId) {
        User user = users.findByIdForUpdate(userId).orElseThrow(() -> new IllegalArgumentException("Utilizador inexistente."));
        String fleetId = attempts.findOwnedBicycle(key.toString(), userId)
                .orElseThrow(() -> new IllegalArgumentException("Tentativa inexistente."));
        Bicycle bicycle = bicycles.findByFleetIdForUpdate(fleetId).orElseThrow();
        PickupAttempt attempt = attempts.findByRequestKey(key.toString()).orElseThrow();
        if (attempt.getStatus() == PickupAttempt.Status.CONCLUIDA) return attempt.getRide().getId();
        if (attempt.getStatus() != PickupAttempt.Status.DESBLOQUEIO_CONFIRMADO || !bicycle.heldForPickup(key.toString())) {
            throw new IllegalStateException("Levantamento não confirmado ou bicicleta não protegida.");
        }
        String depositKey = attempt.getDepositOperationKey() != null ? attempt.getDepositOperationKey() : key.toString();
        var deposit = deposits.findByOperationKey(depositKey)
                .orElseThrow(() -> new IllegalStateException("Caução inexistente."));
        if (deposit.getStatus() != DepositAuthorization.Status.AUTHORIZED) {
            throw new IllegalStateException("A caução não está autorizada.");
        }
        if (rides.findByActiveUserId(userId).isPresent() || bicycle.isUseBlocked()
                || bicycle.getCurrentHub() == null
                || (bicycle.getStatus() != BicycleStatus.DISPONIVEL && bicycle.getStatus() != BicycleStatus.RESERVADA)) {
            throw new IllegalStateException("Levantamento confirmado requer reconciliação do estado da bicicleta.");
        }
        var reservation = reservations.findByActiveUserId(userId);
        Reservation pickupReservation = null;
        if (bicycle.getStatus() == BicycleStatus.RESERVADA) {
            Reservation own = reservation.filter(r -> r.getBicycle().getId().equals(bicycle.getId()))
                    .orElseThrow(() -> new IllegalStateException("Reserva da bicicleta não encontrada."));
            own.pickUp();
            pickupReservation = own;
        }
        Hub pickupHub = bicycle.getCurrentHub();
        Instant now = clock.instant();
        BigDecimal feePaid = pickupReservation != null && pickupReservation.getReservationFeeAmount() != null
                ? pickupReservation.getReservationFeeAmount()
                : BigDecimal.ZERO;
        Usage ride = rides.saveAndFlush(new Usage(user, now, usageProperties.maxDuration(), attempt.getPricePerKm(), lateFee, feePaid, depositKey));
        periods.save(new UsagePeriod(ride, bicycle, pickupReservation, pickupHub, now));
        bicycle.releasePickup(key.toString());
        bicycle.clearLastPosition();
        bicycle.setCurrentHub(null);
        bicycle.setStatus(BicycleStatus.EM_USO);
        bicycle.setLockState(Bicycle.LockState.UNLOCKED);
        attempt.complete(ride);
        events.publishEvent(new PickupReleased(bicycle.getFleetId()));
        return ride.getId();
    }
}
