package pt.ua.tqs.mober.fleet;

import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pt.ua.tqs.mober.user.UserRepository;

/** Liberta os recursos de um levantamento recusado ou com o bloqueio confirmado no local. */
@Service
class PickupCompensationService {
    private final UserRepository users;
    private final BicycleRepository bicycles;
    private final PickupAttemptRepository attempts;
    private final SimulatedDepositService deposits;

    PickupCompensationService(UserRepository users, BicycleRepository bicycles,
            PickupAttemptRepository attempts, SimulatedDepositService deposits) {
        this.users = users; this.bicycles = bicycles; this.attempts = attempts; this.deposits = deposits;
    }

    @Transactional
    void compensate(UUID key, Long userId) {
        compensate(key, userId, false);
    }

    @Transactional
    void confirmSecured(UUID key) {
        Long userId = attempts.findUserIdByKey(key.toString())
                .orElseThrow(() -> new PickupRequestService.PickupNotFound("Tentativa de levantamento inexistente."));
        compensate(key, userId, true);
    }

    private void compensate(UUID key, Long userId, boolean confirmedOnSite) {
        users.findByIdForUpdate(userId).orElseThrow(() -> new IllegalArgumentException("Utilizador inexistente."));
        String fleetId = attempts.findOwnedBicycle(key.toString(), userId)
                .orElseThrow(() -> new IllegalArgumentException("Tentativa inexistente."));
        Bicycle bicycle = bicycles.findByFleetIdForUpdate(fleetId).orElseThrow();
        PickupAttempt attempt = attempts.findByRequestKey(key.toString()).orElseThrow();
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
        deposits.release(key.toString());
        bicycle.releasePickup(key.toString());
        attempt.refuseAfterCompensation();
    }
}
