package pt.ua.deti.tqs.p11.simulator.command;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * A valid command from the platform to one vehicle.
 *
 * @param commandId chosen by the platform, echoed in the response
 * @param expiresAt after this instant the command must be rejected; {@code null} when the platform
 *     gave no deadline (the field is optional in the contract)
 * @param parking where to park; required for {@code park}, {@code null} for the other commands
 */
public record VehicleCommand(
    String fleetId,
    String vehicleId,
    CommandName name,
    UUID commandId,
    Instant expiresAt,
    ParkingSpot parking,
    UUID faultId,
    Long movementVersion,
    BatteryReplacement battery) {

  public VehicleCommand(
      String fleetId,
      String vehicleId,
      CommandName name,
      UUID commandId,
      Instant expiresAt,
      ParkingSpot parking,
      UUID faultId,
      Long movementVersion) {
    this(fleetId, vehicleId, name, commandId, expiresAt, parking, faultId, movementVersion, null);
  }

  public VehicleCommand(
      String fleetId,
      String vehicleId,
      CommandName name,
      UUID commandId,
      Instant expiresAt,
      ParkingSpot parking) {
    this(fleetId, vehicleId, name, commandId, expiresAt, parking, null, null);
  }

  public VehicleCommand {
    Objects.requireNonNull(fleetId, "fleetId");
    Objects.requireNonNull(vehicleId, "vehicleId");
    Objects.requireNonNull(name, "name");
    Objects.requireNonNull(commandId, "commandId");
    if (name == CommandName.SET_BATTERY) {
      Objects.requireNonNull(battery, "battery");
    }
    if (name == CommandName.PARK) {
      Objects.requireNonNull(parking, "parking");
    }
  }

  /** A command other than {@code park}. */
  public VehicleCommand(
      String fleetId, String vehicleId, CommandName name, UUID commandId, Instant expiresAt) {
    this(fleetId, vehicleId, name, commandId, expiresAt, null);
  }

  /**
   * Whether the command arrived too late. The contract rejects a command received after {@code
   * expiresAt}, so at exactly {@code expiresAt} it is still on time.
   */
  public boolean isExpiredAt(Instant now) {
    return expiresAt != null && now.isAfter(expiresAt);
  }
}
