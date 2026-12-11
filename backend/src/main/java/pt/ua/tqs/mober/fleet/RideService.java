package pt.ua.tqs.mober.fleet;

import java.time.Instant;

import org.springframework.stereotype.Service;

@Service
class RideService {
    record HubView(String identifier, String name) { }
    record RideView(Long id, String bicycleFleetId, HubView hub, Instant startedAt) { }
    record ReservedPickup(RideView ride, PickupRequestService.View attempt) { }

    private final PickupRequestService pickups;
    private final UsagePeriodRepository periods;

    RideService(PickupRequestService pickups, UsagePeriodRepository periods) {
        this.pickups = pickups;
        this.periods = periods;
    }

    ReservedPickup pickUp(Long userId) {
        var result = pickups.startReserved(userId);
        var attempt = result.attempt();
        return switch (attempt.outcome()) {
            case STARTED -> new ReservedPickup(rideView(result.reservationId()), attempt);
            case PENDING, MANUAL_REVIEW -> new ReservedPickup(null, attempt);
            case REJECTED -> throw new RideConflict("BICYCLE_NOT_AVAILABLE", "O desbloqueio da bicicleta foi recusado.");
        };
    }

    private RideView rideView(Long reservationId) {
        var period = periods.findRideDetailsByReservationId(reservationId).orElseThrow();
        return new RideView(period.getUsageId(), period.getFleetId(),
                new HubView(period.getHubIdentifier(), period.getHubName()), period.getStartedAt());
    }
}
