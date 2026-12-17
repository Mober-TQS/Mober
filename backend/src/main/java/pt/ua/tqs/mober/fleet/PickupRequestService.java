package pt.ua.tqs.mober.fleet;

import io.swagger.v3.oas.annotations.media.Schema;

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
    @Schema(name = "PickupAttemptView", description = "Resultado de uma tentativa de levantamento")
    record View(
            @Schema(description = "Referência enviada pelo estafeta") UUID requestId,
            @Schema(description = "PENDING (consultar de novo), STARTED, REJECTED ou MANUAL_REVIEW") Outcome outcome) { }

    static class InvalidPickup extends RuntimeException {
        InvalidPickup(String message) { super(message); }
    }
    static class PickupConflict extends RuntimeException {
        private final String code;
        PickupConflict(String message) { this(null, message); }
        PickupConflict(String code, String message) { super(message); this.code = code; }
        /** Código para o cliente distinguir o conflito, ou {@code null}. */
        String code() { return code; }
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
        } catch (PickupPreparationService.ReservationExpired ex) {
            throw new PickupConflict("RESERVATION_EXPIRED", ex.getMessage());
        } catch (IllegalStateException ex) {
            throw new PickupConflict(ex.getMessage());
        }
        return view(requestId, coordinator.start(requestId, userId));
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
