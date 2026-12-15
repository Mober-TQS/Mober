package pt.ua.deti.tqs.p11.simulator.command;

import java.util.Objects;
import pt.ua.deti.tqs.p11.simulator.telemetry.Position;

/**
 * Where a {@code park} command leaves the vehicle.
 *
 * @param hubId the hub, as the platform names it
 * @param position where the hub is, for hubs the scenario does not have; {@code null} if the
 *     platform did not say
 */
public record ParkingSpot(String hubId, Position position) {

  public ParkingSpot {
    Objects.requireNonNull(hubId, "hubId");
  }
}
