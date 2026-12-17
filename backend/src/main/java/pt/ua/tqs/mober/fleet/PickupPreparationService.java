package pt.ua.tqs.mober.fleet;

import java.math.BigDecimal;
import java.time.Clock;
import java.util.UUID;
import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pt.ua.tqs.mober.pricing.Pricing;
import pt.ua.tqs.mober.pricing.PricingService;
import pt.ua.tqs.mober.user.Role;
import pt.ua.tqs.mober.user.User;
import pt.ua.tqs.mober.user.UserRepository;

/** Prepara o levantamento sob bloqueio, sem executar efeitos externos. */
@Service
class PickupPreparationService {
    /** A reserva já tinha expirado: fica expirada e a bicicleta livre, mesmo com o levantamento recusado. */
    static class ReservationExpired extends IllegalStateException {
        ReservationExpired() { super("A tua reserva expirou. Faz uma nova."); }
    }

    private final UserRepository users;
    private final BicycleRepository bicycles;
    private final UsageRepository rides;
    private final ReservationRepository reservations;
    private final PickupAttemptRepository attempts;
    private final FleetProperties properties;
    private final Clock clock;
    private final PricingService pricing;
    private final DepositAuthorizationRepository deposits;
    private final SimulatedDepositService depositService;
    private final EntityManager entityManager;

    PickupPreparationService(UserRepository users, BicycleRepository bicycles, UsageRepository rides,
            ReservationRepository reservations, PickupAttemptRepository attempts, FleetProperties properties, Clock clock,
            PricingService pricing, DepositAuthorizationRepository deposits, SimulatedDepositService depositService,
            EntityManager entityManager) {
        this.users = users;
        this.bicycles = bicycles;
        this.rides = rides;
        this.reservations = reservations;
        this.attempts = attempts;
        this.properties = properties;
        this.clock = clock;
        this.pricing = pricing;
        this.deposits = deposits;
        this.depositService = depositService;
        this.entityManager = entityManager;
    }

    /** Os valores esperados são os que o estafeta viu; só contam sem reserva e um {@code null} não é confirmado. */
    @Transactional(noRollbackFor = ReservationExpired.class)
    PickupAttempt prepare(UUID requestKey, Long userId, String fleetId,
            BigDecimal expectedDepositAmount, BigDecimal expectedPricePerKm) {
        if (requestKey == null || userId == null || fleetId == null || fleetId.isBlank()) {
            throw new IllegalArgumentException("Pedido de levantamento inválido.");
        }
        User user = lockCourier(userId);
        Bicycle bicycle = bicycles.findByFleetIdForUpdate(fleetId)
                .orElseThrow(() -> new PickupBicycleNotFound());
        var existing = attempts.findByRequestKey(requestKey.toString());
        if (existing.isPresent()) {
            if (!existing.get().matches(userId, bicycle.getId())) {
                throw new PickupKeyConflict();
            }
            return existing.get();
        }
        if (rides.findByActiveUserId(userId).isPresent() || attempts.findByPendingUserId(userId).isPresent()) {
            throw new IllegalStateException("Já existe uma utilização ou levantamento pendente.");
        }
        if (bicycle.hasPendingPickup() || attempts.findByPendingBicycleId(bicycle.getId()).isPresent()) {
            throw new IllegalStateException("A bicicleta já tem um levantamento pendente.");
        }
        var reservation = reservations.findByActiveUserId(userId);
        if (reservation.isPresent()) {
            Reservation selected = reservation.get();
            boolean sameBicycle = selected.getBicycle().getId().equals(bicycle.getId());
            if (clock.instant().isBefore(selected.getExpiresAt())) {
                if (!sameBicycle || !eligibleReservedBicycle(bicycle)) {
                    throw new IllegalStateException("A reserva ou bicicleta não é elegível para levantamento.");
                }
                return holdReserved(requestKey, user, bicycle, selected);
            }
            expire(selected, sameBicycle);
            if (sameBicycle) {
                throw new ReservationExpired();
            }
            // A reserva era de outra bicicleta e já tinha expirado: o levantamento segue como se não existisse
        }
        if (!bicycle.isEligibleForBooking(properties.minBatteryPercent())) {
            throw new IllegalStateException("A bicicleta não é elegível para levantamento.");
        }
        // Uma só leitura das tarifas, antes de prender a bicicleta: o que é comparado é o que fica guardado
        Pricing agreed = pricing.confirm(expectedDepositAmount, expectedPricePerKm);
        return hold(requestKey, user, bicycle, agreed.pricePerKm(), agreed.depositAmount());
    }

    /**
     * Como no job de expiração: a bicicleta reservada fica livre e a caução da reserva é libertada.
     * Uma reserva de outra bicicleta só é tocada depois de bloquear essa bicicleta e reler a reserva.
     */
    private void expire(Reservation reservation, boolean sameBicycle) {
        if (!sameBicycle) {
            bicycles.findByFleetIdForUpdate(reservation.getBicycle().getFleetId()).orElseThrow();
            entityManager.refresh(reservation);
        }
        reservation.expire(clock.instant());
        if (reservation.getStatus() == Reservation.Status.EXPIRADA && reservation.getDepositOperationKey() != null) {
            depositService.release(reservation.getDepositOperationKey());
        }
    }

    private boolean eligibleReservedBicycle(Bicycle bicycle) {
        return bicycle.getStatus() == BicycleStatus.RESERVADA
                && bicycle.getCurrentHub() != null && bicycle.getCurrentHub().isActive()
                && !bicycle.isUseBlocked() && bicycle.getBatteryPercent() != null
                && bicycle.getBatteryPercent().compareTo(properties.minBatteryPercent()) >= 0;
    }

    private User lockCourier(Long userId) {
        User user = users.findByIdForUpdate(userId)
                .orElseThrow(() -> new IllegalArgumentException("Utilizador inexistente."));
        if (user.getRole() != Role.COURIER || user.isSuspended()) {
            throw new IllegalArgumentException("O utilizador não pode iniciar uma utilização.");
        }
        return user;
    }

    /** Valem o preço e a caução da reserva; as anteriores à SCRUM-112 não têm caução e usam a que está em vigor. */
    private PickupAttempt holdReserved(UUID requestKey, User user, Bicycle bicycle, Reservation reservation) {
        var deposit = deposits.findReadOnlyByOperationKey(reservation.getDepositOperationKey());
        BigDecimal depositAmount = deposit.map(DepositAuthorization::getAmount)
                .orElseGet(() -> pricing.current().depositAmount());
        PickupAttempt attempt = hold(requestKey, user, bicycle, reservation.getPricePerKm(), depositAmount);
        deposit.ifPresent(found -> attempt.keepReservationDeposit(found.getOperationKey()));
        return attempt;
    }

    private PickupAttempt hold(UUID requestKey, User user, Bicycle bicycle,
            BigDecimal pricePerKm, BigDecimal depositAmount) {
        PickupAttempt attempt = new PickupAttempt(requestKey, user, bicycle, clock.instant(), pricePerKm, depositAmount);
        bicycle.holdForPickup(requestKey.toString());
        return attempts.saveAndFlush(attempt);
    }
}
