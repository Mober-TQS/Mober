package pt.ua.tqs.mober.fleet;

import java.math.BigDecimal;
import java.util.UUID;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pt.ua.tqs.mober.user.UserRepository;

/** Etapas transacionais: nunca espera por MQTT com a transação aberta. */
@Service
class PickupStages {
    record Command(UUID commandId, String vehicleId, Instant expiresAt) { }
    record Snapshot(PickupAttempt.Status status, String commandId) { }
    private final PickupAttemptRepository attempts;
    private final SimulatedDepositService deposits;
    private final UserRepository users;
    private final ReservationRepository reservations;
    private final BigDecimal depositAmount;
    private final PickupCommandRepository commands;
    private final Clock clock;
    private final Duration commandTimeout;
    private final int maxUnlockAttempts;

    PickupStages(PickupAttemptRepository attempts, SimulatedDepositService deposits, UserRepository users,
            PickupCommandRepository commands, Clock clock,
            @Value("${mober.mqtt.command-timeout:PT10S}") Duration commandTimeout,
            @Value("${mober.pickup.max-unlock-attempts:3}") int maxUnlockAttempts,
            @Value("${mober.pickup.deposit-amount:10.00}") BigDecimal depositAmount) {
        this(attempts, deposits, users, null, commands, clock, commandTimeout, maxUnlockAttempts, depositAmount);
    }

    @Autowired
    PickupStages(PickupAttemptRepository attempts, SimulatedDepositService deposits, UserRepository users,
            ReservationRepository reservations, PickupCommandRepository commands, Clock clock,
            @Value("${mober.mqtt.command-timeout:PT10S}") Duration commandTimeout,
            @Value("${mober.pickup.max-unlock-attempts:3}") int maxUnlockAttempts,
            @Value("${mober.pickup.deposit-amount:10.00}") BigDecimal depositAmount) {
        if (depositAmount.signum() <= 0 || depositAmount.scale() > 2) throw new IllegalArgumentException("Caução inválida.");
        this.attempts = attempts;
        this.deposits = deposits;
        this.users = users;
        this.reservations = reservations;
        this.depositAmount = depositAmount;
        if (commandTimeout.isNegative() || commandTimeout.isZero()) throw new IllegalArgumentException("Prazo MQTT inválido.");
        this.commands = commands;
        this.clock = clock;
        this.commandTimeout = commandTimeout;
        if (maxUnlockAttempts < 1) throw new IllegalArgumentException("Limite de desbloqueios inválido.");
        this.maxUnlockAttempts = maxUnlockAttempts;
    }

    @Transactional
    Command authorizeAndPrepare(UUID key, Long userId) {
        // A mesma ordem usada pela preparação: utilizador antes da tentativa.
        users.findByIdForUpdate(userId).orElseThrow(() -> new IllegalArgumentException("Utilizador inexistente."));
        PickupAttempt attempt = lockOwned(key, userId);
        if (attempt.getStatus() != PickupAttempt.Status.PREPARADA) return null;
        String depositKey = key.toString();
        if (reservations != null) {
            depositKey = reservations.findByActiveUserId(userId)
                    .filter(r -> r.getBicycle().getId().equals(attempt.getBicycle().getId()))
                    .map(Reservation::getDepositOperationKey)
                    .filter(k -> k != null && !k.isBlank())
                    .orElse(key.toString());
        }
        DepositAuthorization deposit = deposits.authorize(depositKey, attempt.getUser(), depositAmount);
        if (deposit.getStatus() != DepositAuthorization.Status.AUTHORIZED) {
            throw new IllegalStateException("A autorização da caução não está ativa.");
        }
        attempt.depositAuthorized(depositKey);
        return claim(attempt);
    }

    @Transactional
    Snapshot recordResult(UUID key, Long userId, UUID commandId, MqttUnlockAdapter.Result result) {
        users.findByIdForUpdate(userId).orElseThrow(() -> new IllegalArgumentException("Utilizador inexistente."));
        PickupAttempt attempt = lockOwned(key, userId);
        if (attempt.getStatus() == PickupAttempt.Status.DESBLOQUEIO_PENDENTE
                && commandId.toString().equals(attempt.getCommandId())
                && (attempt.getCommandLeaseUntil() == null || clock.instant().isBefore(attempt.getCommandLeaseUntil()))) {
            commands.findByCommandId(commandId.toString()).ifPresent(item -> item.record(result));
            attempt.unlockResult(commandId, result);
        }
        return snapshot(attempt);
    }

    /** A recuperação reclama a tentativa apenas depois de expirar a concessão anterior. */
    @Transactional
    Command prepareReconciliation(UUID key, Long userId) {
        users.findByIdForUpdate(userId).orElseThrow(() -> new IllegalArgumentException("Utilizador inexistente."));
        PickupAttempt attempt = lockOwned(key, userId);
        return prepareReconciliationLocked(attempt);
    }

    @Transactional
    Command prepareAutomaticReconciliation(UUID key, Long userId) {
        users.findByIdForUpdate(userId).orElseThrow(() -> new IllegalArgumentException("Utilizador inexistente."));
        PickupAttempt attempt = lockOwned(key, userId);
        if (attempt.getStatus() == PickupAttempt.Status.RECONCILIACAO_PENDENTE
                && (attempt.getCommandLeaseUntil() == null || clock.instant().isBefore(attempt.getCommandLeaseUntil()))) return null;
        return prepareReconciliationLocked(attempt);
    }

    private Command prepareReconciliationLocked(PickupAttempt attempt) {
        if (attempt.getStatus() == PickupAttempt.Status.DESBLOQUEIO_PENDENTE) {
            Instant lease = attempt.getCommandLeaseUntil();
            if (lease == null || clock.instant().isBefore(lease)) return null;
            commands.findByCommandId(attempt.getCommandId()).ifPresent(item -> item.record(
                    new MqttUnlockAdapter.Result(MqttUnlockAdapter.Status.UNKNOWN, "LEASE_EXPIRED")));
            attempt.abandonExpiredCommand(clock.instant());
        }
        if (attempt.getStatus() != PickupAttempt.Status.RECONCILIACAO_PENDENTE) return null;
        if (commands.countByAttempt(attempt) >= maxUnlockAttempts) {
            attempt.requireManualReview();
            return null;
        }
        return claim(attempt);
    }

    @Transactional
    boolean claimRecovery(UUID key, Long userId, Instant now, Duration delay) {
        return claimRecovery(key, userId, now, delay, Instant.MIN);
    }

    @Transactional
    boolean claimRecovery(UUID key, Long userId, Instant now, Duration delay, Instant preparationCutoff) {
        users.findByIdForUpdate(userId).orElseThrow(() -> new IllegalArgumentException("Utilizador inexistente."));
        PickupAttempt attempt = lockOwned(key, userId);
        if (!attempt.recoveryDue(now, preparationCutoff)) return false;
        attempt.deferRecoveryUntil(now.plus(delay));
        return true;
    }

    private Command claim(PickupAttempt attempt) {
        UUID commandId = UUID.randomUUID();
        Instant expires = clock.instant().plus(commandTimeout);
        attempt.beginUnlock(commandId);
        attempt.setCommandLeaseUntil(expires.plusSeconds(2));
        commands.save(new PickupCommand(attempt, commandId, expires));
        return new Command(commandId, attempt.getBicycleFleetId(), expires);
    }

    @Transactional
    Snapshot status(UUID key, Long userId) {
        PickupAttempt attempt = attempts.findByRequestKey(key.toString())
                .orElseThrow(() -> new IllegalArgumentException("Tentativa inexistente."));
        if (!attempt.getUserId().equals(userId)) throw new IllegalArgumentException("Tentativa inexistente.");
        return snapshot(attempt);
    }

    private PickupAttempt lockOwned(UUID key, Long userId) {
        PickupAttempt attempt = attempts.findByRequestKey(key.toString())
                .orElseThrow(() -> new IllegalArgumentException("Tentativa inexistente."));
        if (!attempt.getUserId().equals(userId)) throw new IllegalArgumentException("Tentativa inexistente.");
        return attempt;
    }

    private static Snapshot snapshot(PickupAttempt attempt) {
        return new Snapshot(attempt.getStatus(), attempt.getCommandId());
    }
}
