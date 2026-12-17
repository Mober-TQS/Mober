package pt.ua.tqs.mober.fleet;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

class PickupRequestServiceTest {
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
        assertThat(failure).hasNoSuppressedExceptions();
    }

    @Test
    void anExpiredReservationKeepsItsCodeInTheConflict() {
        PickupPreparationService preparation = mock(PickupPreparationService.class);
        PickupRequestService service = new PickupRequestService(preparation, mock(PickupUnlockCoordinator.class),
                mock(PickupStages.class));
        UUID requestId = UUID.randomUUID();
        when(preparation.prepare(requestId, 1L, "bike-1", null, null))
                .thenThrow(new PickupPreparationService.ReservationExpired());

        assertThatThrownBy(() -> service.start(requestId, 1L, "bike-1", null, null))
                .isInstanceOfSatisfying(PickupRequestService.PickupConflict.class,
                        conflict -> assertThat(conflict.code()).isEqualTo("RESERVATION_EXPIRED"));
    }
}
