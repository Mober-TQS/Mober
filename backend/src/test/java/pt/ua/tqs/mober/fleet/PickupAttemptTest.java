package pt.ua.tqs.mober.fleet;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import pt.ua.tqs.mober.user.User;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class PickupAttemptTest {
    private PickupAttempt attempt;
    private UUID command;

    @BeforeEach
    void setUp() {
        User user = mock(User.class);
        Bicycle bicycle = mock(Bicycle.class);
        when(user.getId()).thenReturn(1L);
        when(bicycle.getId()).thenReturn(2L);
        attempt = new PickupAttempt(UUID.randomUUID(), user, bicycle, Instant.parse("2026-01-01T10:00:00Z"),
                new java.math.BigDecimal("0.07"), new java.math.BigDecimal("10.00"));
        command = UUID.randomUUID();
    }

    @Test
    void completesOnlyAfterConfirmedUnlock() {
        assertThat(attempt.matches(1L, 2L)).isTrue();
        assertThat(attempt.matches(1L, 3L)).isFalse();
        assertThatThrownBy(() -> attempt.complete(mock(Usage.class))).isInstanceOf(IllegalStateException.class);
        attempt.depositAuthorized();
        attempt.beginUnlock(command);
        assertThatThrownBy(() -> attempt.unlockResult(UUID.randomUUID(),
                new MqttUnlockAdapter.Result(MqttUnlockAdapter.Status.COMPLETED, null)))
                .isInstanceOf(IllegalArgumentException.class);
        attempt.unlockResult(command, new MqttUnlockAdapter.Result(MqttUnlockAdapter.Status.COMPLETED, null));
        attempt.complete(mock(Usage.class));
        assertThat(attempt.getStatus()).isEqualTo(PickupAttempt.Status.CONCLUIDA);
        assertThat(attempt.getPendingUserId()).isNull();
        assertThat(attempt.getPendingBicycleId()).isNull();
    }

    @Test
    void unknownOutcomeKeepsResourcesPendingUntilReconciliation() {
        attempt.depositAuthorized();
        attempt.beginUnlock(command);
        attempt.unlockResult(command, new MqttUnlockAdapter.Result(MqttUnlockAdapter.Status.UNKNOWN, "TIMEOUT"));
        assertThat(attempt.getStatus()).isEqualTo(PickupAttempt.Status.RECONCILIACAO_PENDENTE);
        assertThat(attempt.getPendingUserId()).isEqualTo(1L);
        assertThat(attempt.getPendingBicycleId()).isEqualTo(2L);
        assertThatThrownBy(() -> attempt.beginUnlock(command)).isInstanceOf(IllegalArgumentException.class);
        UUID retry = UUID.randomUUID();
        attempt.beginUnlock(retry);
        assertThat(attempt.getCommandId()).isEqualTo(retry.toString());
        attempt.unlockResult(retry, new MqttUnlockAdapter.Result(MqttUnlockAdapter.Status.REJECTED, "FAULT"));
        assertThat(attempt.getPendingBicycleId()).isEqualTo(2L);
        assertThatThrownBy(attempt::refuseAfterCompensation).isInstanceOf(IllegalStateException.class);
        assertThat(attempt.getPendingBicycleId()).isEqualTo(2L);
    }

    @Test
    void expiresPreparationOnlyWhenPreparedAndClearsPendingResources() {
        attempt.expirePreparation();
        assertThat(attempt.getStatus()).isEqualTo(PickupAttempt.Status.RECUSADA);
        assertThat(attempt.getPendingUserId()).isNull();
        assertThat(attempt.getPendingBicycleId()).isNull();
        assertThatThrownBy(attempt::expirePreparation).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void expirePreparationRejectsAuthorizedAttempt() {
        attempt.depositAuthorized();
        assertThatThrownBy(attempt::expirePreparation).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void recoveryDueForPreparedDependsOnPreparationCutoffAndDeferral() {
        Instant createdAt = Instant.parse("2026-01-01T10:00:00Z");
        Instant now = createdAt.plusSeconds(120);
        assertThat(attempt.recoveryDue(now)).isFalse();
        assertThat(attempt.recoveryDue(now, createdAt.minusSeconds(1))).isFalse();
        assertThat(attempt.recoveryDue(now, createdAt)).isTrue();
        assertThat(attempt.recoveryDue(now, createdAt.plusSeconds(1))).isTrue();
        attempt.deferRecoveryUntil(now.plusSeconds(30));
        assertThat(attempt.recoveryDue(now, createdAt)).isFalse();
        assertThat(attempt.recoveryDue(now.plusSeconds(30), createdAt)).isTrue();
    }
}
