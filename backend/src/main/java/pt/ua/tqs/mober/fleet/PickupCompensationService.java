package pt.ua.tqs.mober.fleet;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pt.ua.tqs.mober.user.UserRepository;

/** Liberta os recursos de um levantamento recusado ou com o bloqueio confirmado no local. */
@Service
class PickupCompensationService {
    private record LockedAttempt(Bicycle bicycle, PickupAttempt attempt) { }
    /** Uma tentativa cujo desbloqueio ficou incerto e que espera a verificação da bicicleta no posto. */
    @Schema(description = "Levantamento à espera de verificação no posto")
    record PendingReview(
            @Schema(description = "Referência do pedido de levantamento") UUID requestId,
            @Schema(description = "Bicicleta a verificar") String bicycleFleetId,
            @Schema(description = "Hub onde a bicicleta deve estar; vazio se desconhecido") RideHubView hub,
            @Schema(description = "Quando o pedido foi feito") Instant createdAt) { }

    private final org.springframework.context.ApplicationEventPublisher events;

    private final UserRepository users;
    private final BicycleRepository bicycles;
    private final PickupAttemptRepository attempts;
    private final SimulatedDepositService deposits;
    private final ReservationRepository reservations;

    @Autowired
    PickupCompensationService(UserRepository users, BicycleRepository bicycles,
            PickupAttemptRepository attempts, SimulatedDepositService deposits, ReservationRepository reservations,
            org.springframework.context.ApplicationEventPublisher events) {
        this.events = events;
        this.users = users; this.bicycles = bicycles; this.attempts = attempts; this.deposits = deposits;
        this.reservations = reservations;
    }

    @Transactional
    void compensate(UUID key, Long userId) {
        compensate(key, userId, false);
    }

    @Transactional(readOnly = true)
    List<PendingReview> pendingReviews() {
        return attempts.findAwaitingManualReview().stream().map(attempt -> {
            Hub hub = attempt.getBicycle().getCurrentHub();
            return new PendingReview(UUID.fromString(attempt.getRequestKey()), attempt.getBicycleFleetId(),
                    hub == null ? null : new RideHubView(hub.getIdentifier(), hub.getName()),
                    attempt.getCreatedAt());
        }).toList();
    }

    @Transactional
    void confirmSecured(UUID key) {
        Long userId = attempts.findUserIdByKey(key.toString())
                .orElseThrow(() -> new PickupRequestService.PickupNotFound("Tentativa de levantamento inexistente."));
        compensate(key, userId, true);
    }

    @Transactional
    void releaseAbandonedPreparation(UUID key, Long userId, Instant preparationCutoff) {
        LockedAttempt locked = lockOwnedResources(key, userId);
        PickupAttempt attempt = locked.attempt();
        if (attempt.getStatus() != PickupAttempt.Status.PREPARADA
                || attempt.getCreatedAt().isAfter(preparationCutoff)) {
            return;
        }
        locked.bicycle().releasePickup(key.toString());
        attempt.expirePreparation();
        events.publishEvent(new PickupReleased(locked.bicycle().getFleetId()));
    }

    private void compensate(UUID key, Long userId, boolean confirmedOnSite) {
        LockedAttempt locked = lockOwnedResources(key, userId);
        Bicycle bicycle = locked.bicycle();
        PickupAttempt attempt = locked.attempt();
        if (attempt.getStatus() == PickupAttempt.Status.RECUSADA) return;
        if (confirmedOnSite) {
            if (attempt.getStatus() != PickupAttempt.Status.REVISAO_MANUAL) {
                throw new PickupRequestService.PickupConflict("O levantamento não aguarda revisão manual.");
            }
            attempt.confirmSecured();
        }
        if (attempt.getStatus() != PickupAttempt.Status.RECUSA_CONFIRMADA || !bicycle.heldForPickup(key.toString())) {
            throw new IllegalStateException("A tentativa não pode ser compensada automaticamente.");
        }
        String depositKey = attempt.getDepositOperationKey() != null ? attempt.getDepositOperationKey() : key.toString();
        // A caução autorizada na reserva continua a pertencer à reserva ativa e é reutilizada noutra tentativa;
        // só é libertada quando a reserva expira ou, após o levantamento, na devolução.
        if (!heldByActiveReservation(userId, depositKey)) {
            deposits.release(depositKey);
        }
        bicycle.releasePickup(key.toString());
        attempt.refuseAfterCompensation();
        events.publishEvent(new PickupReleased(bicycle.getFleetId()));
    }

    private boolean heldByActiveReservation(Long userId, String depositKey) {
        return reservations != null && reservations.findByActiveUserId(userId)
                .filter(r -> r.getStatus() == Reservation.Status.ATIVA)
                .map(Reservation::getDepositOperationKey)
                .filter(depositKey::equals)
                .isPresent();
    }

    private LockedAttempt lockOwnedResources(UUID key, Long userId) {
        users.findByIdForUpdate(userId).orElseThrow(() -> new IllegalArgumentException("Utilizador inexistente."));
        String fleetId = attempts.findOwnedBicycle(key.toString(), userId)
                .orElseThrow(() -> new IllegalArgumentException("Tentativa inexistente."));
        Bicycle bicycle = bicycles.findByFleetIdForUpdate(fleetId).orElseThrow();
        PickupAttempt attempt = attempts.findByRequestKey(key.toString()).orElseThrow();
        return new LockedAttempt(bicycle, attempt);
    }
}
