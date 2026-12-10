package pt.ua.tqs.mober.fleet;

import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pt.ua.tqs.mober.user.UserRepository;

/** Compensa somente uma recusa sem qualquer resultado anterior indeterminado. */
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
        users.findByIdForUpdate(userId).orElseThrow(() -> new IllegalArgumentException("Utilizador inexistente."));
        String fleetId = attempts.findOwnedBicycle(key.toString(), userId)
                .orElseThrow(() -> new IllegalArgumentException("Tentativa inexistente."));
        Bicycle bicycle = bicycles.findByFleetIdForUpdate(fleetId).orElseThrow();
        PickupAttempt attempt = attempts.findByRequestKey(key.toString()).orElseThrow();
        if (attempt.getStatus() == PickupAttempt.Status.RECUSADA) return;
        if (attempt.getStatus() != PickupAttempt.Status.RECUSA_CONFIRMADA || !bicycle.heldForPickup(key.toString())) {
            throw new IllegalStateException("A tentativa não pode ser compensada automaticamente.");
        }
        deposits.release(key.toString());
        bicycle.releasePickup(key.toString());
        attempt.refuseAfterCompensation();
    }
}
