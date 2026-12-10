package pt.ua.tqs.mober.fleet;

import java.time.Clock;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pt.ua.tqs.mober.user.Role;
import pt.ua.tqs.mober.user.User;
import pt.ua.tqs.mober.user.UserRepository;

/** Prepara o levantamento sob bloqueio, sem executar efeitos externos. */
@Service
class PickupPreparationService {
    private final UserRepository users;
    private final BicycleRepository bicycles;
    private final UsageRepository rides;
    private final ReservationRepository reservations;
    private final PickupAttemptRepository attempts;
    private final FleetProperties properties;
    private final Clock clock;

    PickupPreparationService(UserRepository users, BicycleRepository bicycles, UsageRepository rides,
            ReservationRepository reservations, PickupAttemptRepository attempts, FleetProperties properties, Clock clock) {
        this.users = users;
        this.bicycles = bicycles;
        this.rides = rides;
        this.reservations = reservations;
        this.attempts = attempts;
        this.properties = properties;
        this.clock = clock;
    }

    @Transactional
    PickupAttempt prepare(UUID requestKey, Long userId, String fleetId) {
        if (requestKey == null || userId == null || fleetId == null || fleetId.isBlank()) {
            throw new IllegalArgumentException("Pedido de levantamento inválido.");
        }
        User user = users.findByIdForUpdate(userId)
                .orElseThrow(() -> new IllegalArgumentException("Utilizador inexistente."));
        if (user.getRole() != Role.COURIER || user.isSuspended()) {
            throw new IllegalArgumentException("O utilizador não pode iniciar uma utilização.");
        }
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
            if (!selected.getBicycle().getId().equals(bicycle.getId())
                    || !clock.instant().isBefore(selected.getExpiresAt())
                    || bicycle.getStatus() != BicycleStatus.RESERVADA
                    || bicycle.getCurrentHub() == null || !bicycle.getCurrentHub().isActive()
                    || bicycle.isFaultBlocked() || bicycle.getBatteryPercent() == null
                    || bicycle.getBatteryPercent().compareTo(properties.minBatteryPercent()) < 0) {
                throw new IllegalStateException("A reserva ou bicicleta não é elegível para levantamento.");
            }
        } else if (!bicycle.isEligibleForBooking(properties.minBatteryPercent())) {
            throw new IllegalStateException("A bicicleta não é elegível para levantamento.");
        }
        PickupAttempt attempt = new PickupAttempt(requestKey, user, bicycle, clock.instant());
        bicycle.holdForPickup(requestKey.toString());
        return attempts.saveAndFlush(attempt);
    }
}
