package pt.ua.deti.tqs.p11.simulator.event;

import java.util.Objects;
import pt.ua.deti.tqs.p11.simulator.telemetry.LockState;

/**
 * Reports that a vehicle's physical lock changed state while paused or resumed mid-trip.
 *
 * @param fleetId fleet identifier
 * @param vehicleId vehicle identifier
 * @param lockState new lock state ({@link LockState#LOCKED} or {@link LockState#UNLOCKED})
 */
public record LockChangedEvent(String fleetId, String vehicleId, LockState lockState) {

  public LockChangedEvent {
    Objects.requireNonNull(fleetId, "fleetId");
    Objects.requireNonNull(vehicleId, "vehicleId");
    Objects.requireNonNull(lockState, "lockState");
  }
}
