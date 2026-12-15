package pt.ua.tqs.mober.fleet;

import java.math.BigDecimal;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Coordena transações separadas antes e depois do contacto com o simulador. */
@Service
class PickupRequestService {
    enum Outcome { PENDING, STARTED, REJECTED, MANUAL_REVIEW }
    record View(UUID requestId, Outcome outcome) { }
    record ReservedResult(Long reservationId, View attempt) { }

    static class InvalidPickup extends RuntimeException {
        InvalidPickup(String message) { super(message); }
    }
    static class PickupConflict extends RuntimeException {
        PickupConflict(String message) { super(message); }
    }
    static class PickupNotFound extends RuntimeException {
        PickupNotFound(String message) { super(message); }
    }

    private final PickupPreparationService preparation;
    private final PickupUnlockCoordinator coordinator;
    private final PickupStages stages;

    PickupRequestService(PickupPreparationService preparation, PickupUnlockCoordinator coordinator, PickupStages stages) {
        this.preparation = preparation;
        this.coordinator = coordinator;
        this.stages = stages;
    }

    @Transactional(propagation = Propagation.NEVER)
    View start(UUID requestId, Long userId, String bicycleFleetId,
            BigDecimal expectedDepositAmount, BigDecimal expectedPricePerKm) {
        try {
            preparation.prepare(requestId, userId, bicycleFleetId, expectedDepositAmount, expectedPricePerKm);
        } catch (PickupBicycleNotFound ex) {
            throw new PickupNotFound(ex.getMessage());
        } catch (PickupKeyConflict | DataIntegrityViolationException ex) {
            throw new PickupConflict("Não é possível usar esta referência de pedido.");
        } catch (IllegalArgumentException ex) {
            throw new InvalidPickup(ex.getMessage());
        } catch (IllegalStateException ex) {
            throw new PickupConflict(ex.getMessage());
        }
        return view(requestId, coordinator.start(requestId, userId));
    }

    @Transactional(propagation = Propagation.NEVER)
    ReservedResult startReserved(Long userId) {
        UUID requestId = UUID.randomUUID();
        Long reservationId = preparation.prepareReserved(requestId, userId);
        try {
            return new ReservedResult(reservationId, view(requestId, coordinator.start(requestId, userId)));
        } catch (RuntimeException ex) {
            try {
                coordinator.abortAbandonedPreparation(requestId, userId);
            } catch (RuntimeException cleanupEx) {
                ex.addSuppressed(cleanupEx);
            }
            throw ex;
        }
    }

    View status(UUID requestId, Long userId) {
        try {
            return view(requestId, stages.status(requestId, userId));
        } catch (IllegalArgumentException ex) {
            throw new PickupNotFound("Tentativa de levantamento inexistente.");
        }
    }

    private static View view(UUID requestId, PickupStages.Snapshot snapshot) {
        Outcome outcome = switch (snapshot.status()) {
            case CONCLUIDA -> Outcome.STARTED;
            case RECUSADA -> Outcome.REJECTED;
            case REVISAO_MANUAL -> Outcome.MANUAL_REVIEW;
            default -> Outcome.PENDING;
        };
        return new View(requestId, outcome);
    }
}
