package pt.ua.tqs.mober.fleet;

import java.time.Instant;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** A emissão ocorre somente depois de confirmada a transação que guarda o comando. */
@Service
class PickupUnlockCoordinator {
    private final PickupStages stages;
    private final MqttUnlockAdapter mqtt;
    private final PickupCompletionService completion;
    private final PickupCompensationService compensation;

    PickupUnlockCoordinator(PickupStages stages, MqttUnlockAdapter mqtt,
            PickupCompletionService completion, PickupCompensationService compensation) {
        this.stages = stages;
        this.mqtt = mqtt;
        this.completion = completion;
        this.compensation = compensation;
    }

    @Transactional(propagation = Propagation.NEVER)
    PickupStages.Snapshot start(UUID key, Long userId) {
        PickupStages.Command command = stages.authorizeAndPrepare(key, userId);
        if (command == null) return resume(key, userId, stages.status(key, userId));
        MqttUnlockAdapter.Result result = mqtt.unlock(command.vehicleId(), command.commandId(), command.expiresAt(), command.movementVersion());
        return resume(key, userId, stages.recordResult(key, userId, command.commandId(), result));
    }

    /** Repetir unlock é idempotente no simulador; um novo fracasso mantém o estado pendente. */
    @Transactional(propagation = Propagation.NEVER)
    PickupStages.Snapshot reconcile(UUID key, Long userId) {
        PickupStages.Command command = stages.prepareReconciliation(key, userId);
        if (command == null) return resume(key, userId, stages.status(key, userId));
        MqttUnlockAdapter.Result result = mqtt.unlock(command.vehicleId(), command.commandId(), command.expiresAt(), command.movementVersion());
        return resume(key, userId, stages.recordResult(key, userId, command.commandId(), result));
    }

    @Transactional(propagation = Propagation.NEVER)
    PickupStages.Snapshot recover(UUID key, Long userId) {
        return recover(key, userId, Instant.MIN);
    }

    @Transactional(propagation = Propagation.NEVER)
    PickupStages.Snapshot recover(UUID key, Long userId, Instant preparationCutoff) {
        PickupStages.Command command = stages.prepareAutomaticReconciliation(key, userId);
        if (command == null) {
            PickupStages.Snapshot snapshot = stages.status(key, userId);
            if (snapshot.status() == PickupAttempt.Status.PREPARADA) {
                compensation.releaseAbandonedPreparation(key, userId, preparationCutoff);
                return stages.status(key, userId);
            }
            return resume(key, userId, snapshot);
        }
        MqttUnlockAdapter.Result result = mqtt.unlock(command.vehicleId(), command.commandId(), command.expiresAt(), command.movementVersion());
        return resume(key, userId, stages.recordResult(key, userId, command.commandId(), result));
    }

    @Transactional(propagation = Propagation.NEVER)
    void abortAbandonedPreparation(UUID key, Long userId) {
        compensation.releaseAbandonedPreparation(key, userId, Instant.MAX);
    }

    private PickupStages.Snapshot resume(UUID key, Long userId, PickupStages.Snapshot snapshot) {
        if (snapshot.status() == PickupAttempt.Status.DESBLOQUEIO_CONFIRMADO) completion.complete(key, userId);
        else if (snapshot.status() == PickupAttempt.Status.RECUSA_CONFIRMADA) compensation.compensate(key, userId);
        else return snapshot;
        return stages.status(key, userId);
    }
}
