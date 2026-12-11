package pt.ua.tqs.mober.fleet;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Retoma trabalho interrompido, sem manter transações abertas durante MQTT. */
@Component
class PickupRecovery {
    private static final Logger log = LoggerFactory.getLogger(PickupRecovery.class);
    private final PickupAttemptRepository attempts;
    private final PickupStages stages;
    private final PickupUnlockCoordinator coordinator;
    private final Clock clock;
    private final int batchSize;
    private final Duration retryDelay;

    PickupRecovery(PickupAttemptRepository attempts, PickupStages stages, PickupUnlockCoordinator coordinator,
            Clock clock, @Value("${mober.pickup.recovery-batch-size:25}") int batchSize,
            @Value("${mober.pickup.recovery-retry-delay:PT30S}") Duration retryDelay) {
        if (batchSize < 1 || retryDelay.isNegative() || retryDelay.isZero()) {
            throw new IllegalArgumentException("Configuração da recuperação inválida.");
        }
        this.attempts = attempts;
        this.stages = stages;
        this.coordinator = coordinator;
        this.clock = clock;
        this.batchSize = batchSize;
        this.retryDelay = retryDelay;
    }

    @Scheduled(fixedDelayString = "${mober.pickup.recovery-interval-ms:15000}",
            initialDelayString = "${mober.pickup.recovery-initial-delay-ms:15000}")
    void recover() {
        Instant now = clock.instant();
        for (var candidate : attempts.findRecoveryCandidates(now, PageRequest.of(0, batchSize))) {
            try {
                UUID key = UUID.fromString(candidate.getRequestKey());
                Long userId = candidate.getUserId();
                if (!stages.claimRecovery(key, userId, clock.instant(), retryDelay)) continue;
                var result = coordinator.recover(key, userId);
                if (result.status() == PickupAttempt.Status.REVISAO_MANUAL) {
                    log.warn("Tentativa {} exige verificação do bloqueio da bicicleta", key);
                    continue;
                }
                log.info("Recuperação da tentativa {}: {}", key, result.status());
            } catch (RuntimeException ex) {
                log.warn("Não foi possível recuperar a tentativa {}", candidate.getRequestKey(), ex);
            }
        }
    }
}
