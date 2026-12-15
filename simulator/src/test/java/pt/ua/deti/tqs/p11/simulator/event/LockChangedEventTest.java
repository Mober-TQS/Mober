package pt.ua.deti.tqs.p11.simulator.event;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import pt.ua.deti.tqs.p11.simulator.telemetry.LockState;

class LockChangedEventTest {

  @Test
  void constructor_preservesFields() {
    LockChangedEvent event = new LockChangedEvent("fleet-01", "bike-0001", LockState.LOCKED);

    assertThat(event.fleetId()).isEqualTo("fleet-01");
    assertThat(event.vehicleId()).isEqualTo("bike-0001");
    assertThat(event.lockState()).isEqualTo(LockState.LOCKED);
  }

  @Test
  void constructor_rejectsNullFields() {
    assertThatThrownBy(() -> new LockChangedEvent(null, "bike-0001", LockState.LOCKED))
        .isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> new LockChangedEvent("fleet-01", null, LockState.LOCKED))
        .isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> new LockChangedEvent("fleet-01", "bike-0001", null))
        .isInstanceOf(NullPointerException.class);
  }
}
