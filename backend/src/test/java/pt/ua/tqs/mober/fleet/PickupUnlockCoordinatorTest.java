package pt.ua.tqs.mober.fleet;

import java.util.UUID;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class PickupUnlockCoordinatorTest {
    @Test
    void persistsCommandBeforeSendingAndRecordsResult() {
        PickupStages stages = mock(PickupStages.class);
        MqttUnlockAdapter mqtt = mock(MqttUnlockAdapter.class);
        PickupCompletionService completion = mock(PickupCompletionService.class);
        PickupCompensationService compensation = mock(PickupCompensationService.class);
        UUID key = UUID.randomUUID();
        UUID command = UUID.randomUUID();
        Instant expires = Instant.parse("2030-01-01T00:00:00Z");
        var result = new MqttUnlockAdapter.Result(MqttUnlockAdapter.Status.COMPLETED, null);
        var snapshot = new PickupStages.Snapshot(PickupAttempt.Status.DESBLOQUEIO_CONFIRMADO, command.toString());
        when(stages.authorizeAndPrepare(key, 1L)).thenReturn(new PickupStages.Command(command, "bike-1", expires, 1L));
        when(mqtt.unlock("bike-1", command, expires, 1L)).thenReturn(result);
        when(stages.recordResult(key, 1L, command, result)).thenReturn(snapshot);
        var completed = new PickupStages.Snapshot(PickupAttempt.Status.CONCLUIDA, command.toString());
        when(stages.status(key, 1L)).thenReturn(completed);
        assertThat(new PickupUnlockCoordinator(stages, mqtt, completion, compensation).start(key, 1L)).isEqualTo(completed);
        var order = inOrder(stages, mqtt);
        order.verify(stages).authorizeAndPrepare(key, 1L);
        order.verify(mqtt).unlock("bike-1", command, expires, 1L);
        order.verify(stages).recordResult(key, 1L, command, result);
        verify(completion).complete(key, 1L);
    }

    @Test
    void repeatedPendingAttemptDoesNotSendAgain() {
        PickupStages stages = mock(PickupStages.class);
        MqttUnlockAdapter mqtt = mock(MqttUnlockAdapter.class);
        PickupCompletionService completion = mock(PickupCompletionService.class);
        PickupCompensationService compensation = mock(PickupCompensationService.class);
        UUID key = UUID.randomUUID();
        var pending = new PickupStages.Snapshot(PickupAttempt.Status.DESBLOQUEIO_PENDENTE, UUID.randomUUID().toString());
        when(stages.status(key, 1L)).thenReturn(pending);
        assertThat(new PickupUnlockCoordinator(stages, mqtt, completion, compensation).start(key, 1L)).isEqualTo(pending);
        verifyNoInteractions(mqtt);
    }

    @Test
    void recoverReleasesAbandonedPreparationWhenStillPrepared() {
        PickupStages stages = mock(PickupStages.class);
        MqttUnlockAdapter mqtt = mock(MqttUnlockAdapter.class);
        PickupCompletionService completion = mock(PickupCompletionService.class);
        PickupCompensationService compensation = mock(PickupCompensationService.class);
        UUID key = UUID.randomUUID();
        Instant cutoff = Instant.parse("2026-01-01T00:00:00Z");
        var prepared = new PickupStages.Snapshot(PickupAttempt.Status.PREPARADA, null);
        var refused = new PickupStages.Snapshot(PickupAttempt.Status.RECUSADA, null);
        when(stages.prepareAutomaticReconciliation(key, 1L)).thenReturn(null);
        when(stages.status(key, 1L)).thenReturn(prepared, refused);

        var result = new PickupUnlockCoordinator(stages, mqtt, completion, compensation).recover(key, 1L, cutoff);

        assertThat(result).isEqualTo(refused);
        verify(compensation).releaseAbandonedPreparation(key, 1L, cutoff);
        verifyNoInteractions(mqtt, completion);
    }

    @Test
    void abortAbandonedPreparationDelegatesWithMaxCutoff() {
        PickupStages stages = mock(PickupStages.class);
        MqttUnlockAdapter mqtt = mock(MqttUnlockAdapter.class);
        PickupCompletionService completion = mock(PickupCompletionService.class);
        PickupCompensationService compensation = mock(PickupCompensationService.class);
        UUID key = UUID.randomUUID();

        new PickupUnlockCoordinator(stages, mqtt, completion, compensation).abortAbandonedPreparation(key, 1L);

        verify(compensation).releaseAbandonedPreparation(key, 1L, Instant.MAX);
        verifyNoInteractions(stages, mqtt, completion);
    }
}
