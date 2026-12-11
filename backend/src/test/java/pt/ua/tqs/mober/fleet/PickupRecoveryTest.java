package pt.ua.tqs.mober.fleet;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageRequest;
import static org.mockito.Mockito.*;

class PickupRecoveryTest {
    @Test
    void failedAttemptDoesNotPreventNextRecovery() {
        var attempts = mock(PickupAttemptRepository.class);
        var stages = mock(PickupStages.class);
        var coordinator = mock(PickupUnlockCoordinator.class);
        var first = mock(PickupAttemptRepository.RecoveryCandidate.class);
        var second = mock(PickupAttemptRepository.RecoveryCandidate.class);
        var now = Instant.parse("2026-01-01T00:00:00Z");
        var preparationCutoff = now.minus(Duration.ofMinutes(2));
        var key1 = UUID.randomUUID();
        var key2 = UUID.randomUUID();
        when(first.getRequestKey()).thenReturn(key1.toString());
        when(first.getUserId()).thenReturn(1L);
        when(second.getRequestKey()).thenReturn(key2.toString());
        when(second.getUserId()).thenReturn(2L);
        when(attempts.findRecoveryCandidates(now, preparationCutoff, PageRequest.of(0, 5)))
                .thenReturn(List.of(first, second));
        when(stages.claimRecovery(key1, 1L, now, Duration.ofSeconds(30), preparationCutoff)).thenReturn(true);
        when(stages.claimRecovery(key2, 2L, now, Duration.ofSeconds(30), preparationCutoff)).thenReturn(true);
        when(coordinator.recover(key1, 1L, preparationCutoff)).thenThrow(new IllegalStateException("test"));
        when(coordinator.recover(key2, 2L, preparationCutoff))
                .thenReturn(new PickupStages.Snapshot(PickupAttempt.Status.CONCLUIDA, null));
        new PickupRecovery(attempts, stages, coordinator, Clock.fixed(now, ZoneOffset.UTC), 5, Duration.ofSeconds(30))
                .recover();
        verify(coordinator).recover(key1, 1L, preparationCutoff);
        verify(coordinator).recover(key2, 2L, preparationCutoff);
    }

    @Test
    void doesNotProcessAttemptClaimedByAnotherInstance() {
        var attempts = mock(PickupAttemptRepository.class);
        var stages = mock(PickupStages.class);
        var coordinator = mock(PickupUnlockCoordinator.class);
        var candidate = mock(PickupAttemptRepository.RecoveryCandidate.class);
        var now = Instant.parse("2026-01-01T00:00:00Z");
        var preparationCutoff = now.minus(Duration.ofMinutes(2));
        var key = UUID.randomUUID();
        when(candidate.getRequestKey()).thenReturn(key.toString());
        when(candidate.getUserId()).thenReturn(1L);
        when(attempts.findRecoveryCandidates(now, preparationCutoff, PageRequest.of(0, 5)))
                .thenReturn(List.of(candidate));
        new PickupRecovery(attempts, stages, coordinator, Clock.fixed(now, ZoneOffset.UTC), 5, Duration.ofSeconds(30))
                .recover();
        verifyNoInteractions(coordinator);
    }

    @Test
    void forwardsConfiguredPreparationTtlCutoffToCandidatesClaimAndCoordinator() {
        var attempts = mock(PickupAttemptRepository.class);
        var stages = mock(PickupStages.class);
        var coordinator = mock(PickupUnlockCoordinator.class);
        var candidate = mock(PickupAttemptRepository.RecoveryCandidate.class);
        var now = Instant.parse("2026-01-01T00:05:00Z");
        var preparationTtl = Duration.ofMinutes(3);
        var expectedCutoff = now.minus(preparationTtl);
        var retryDelay = Duration.ofSeconds(45);
        var key = UUID.randomUUID();
        when(candidate.getRequestKey()).thenReturn(key.toString());
        when(candidate.getUserId()).thenReturn(7L);
        when(attempts.findRecoveryCandidates(now, expectedCutoff, PageRequest.of(0, 10)))
                .thenReturn(List.of(candidate));
        when(stages.claimRecovery(key, 7L, now, retryDelay, expectedCutoff)).thenReturn(true);
        when(coordinator.recover(key, 7L, expectedCutoff))
                .thenReturn(new PickupStages.Snapshot(PickupAttempt.Status.RECUSADA, null));

        new PickupRecovery(attempts, stages, coordinator, Clock.fixed(now, ZoneOffset.UTC),
                10, retryDelay, preparationTtl).recover();

        verify(attempts).findRecoveryCandidates(now, expectedCutoff, PageRequest.of(0, 10));
        verify(stages).claimRecovery(key, 7L, now, retryDelay, expectedCutoff);
        verify(coordinator).recover(key, 7L, expectedCutoff);
    }
}
