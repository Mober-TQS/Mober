package pt.ua.tqs.mober.fleet;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class PickupRequestServiceTest {
    @Test
    void startReservedAbortsAbandonedPreparationWhenCoordinatorStartFails() {
        PickupPreparationService preparation = mock(PickupPreparationService.class);
        PickupUnlockCoordinator coordinator = mock(PickupUnlockCoordinator.class);
        PickupStages stages = mock(PickupStages.class);
        PickupRequestService service = new PickupRequestService(preparation, coordinator, stages);
        IllegalStateException failure = new IllegalStateException("A autorização da caução não está ativa.");

        when(preparation.prepareReserved(any(UUID.class), eq(1L))).thenReturn(99L);
        when(coordinator.start(any(UUID.class), eq(1L))).thenThrow(failure);

        assertThatThrownBy(() -> service.startReserved(1L)).isSameAs(failure);

        ArgumentCaptor<UUID> keyCaptor = ArgumentCaptor.forClass(UUID.class);
        verify(preparation).prepareReserved(keyCaptor.capture(), eq(1L));
        UUID generatedKey = keyCaptor.getValue();
        verify(coordinator).start(generatedKey, 1L);
        verify(coordinator).abortAbandonedPreparation(generatedKey, 1L);
    }

    @Test
    void startReservedAttachesCleanupFailureAsSuppressedException() {
        PickupPreparationService preparation = mock(PickupPreparationService.class);
        PickupUnlockCoordinator coordinator = mock(PickupUnlockCoordinator.class);
        PickupStages stages = mock(PickupStages.class);
        PickupRequestService service = new PickupRequestService(preparation, coordinator, stages);
        IllegalStateException primaryFailure = new IllegalStateException("Falha na TX2.");
        RuntimeException cleanupFailure = new RuntimeException("Falha na limpeza.");

        when(preparation.prepareReserved(any(UUID.class), eq(1L))).thenReturn(99L);
        when(coordinator.start(any(UUID.class), eq(1L))).thenThrow(primaryFailure);
        doThrow(cleanupFailure).when(coordinator).abortAbandonedPreparation(any(UUID.class), eq(1L));

        assertThatThrownBy(() -> service.startReserved(1L))
                .isSameAs(primaryFailure)
                .hasSuppressedException(cleanupFailure);
    }

    @Test
    void startPreservesPreparedAttemptForIdempotentRetryWhenCoordinatorFails() {
        PickupPreparationService preparation = mock(PickupPreparationService.class);
        PickupUnlockCoordinator coordinator = mock(PickupUnlockCoordinator.class);
        PickupStages stages = mock(PickupStages.class);
        PickupRequestService service = new PickupRequestService(preparation, coordinator, stages);
        UUID requestId = UUID.randomUUID();
        IllegalStateException failure = new IllegalStateException("Falha temporária.");

        when(coordinator.start(requestId, 1L)).thenThrow(failure);

        assertThatThrownBy(() -> service.start(requestId, 1L, "bike-1", null, null)).isSameAs(failure);

        verify(preparation).prepare(requestId, 1L, "bike-1", null, null);
        verify(coordinator).start(requestId, 1L);
        verify(coordinator, never()).abortAbandonedPreparation(any(), any());
        assertThat(failure).hasNoSuppressedExceptions();
    }
}
