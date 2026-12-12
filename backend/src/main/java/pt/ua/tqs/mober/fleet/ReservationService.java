package pt.ua.tqs.mober.fleet;

import java.time.Clock;
import java.time.Instant;
import java.util.Optional;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import pt.ua.tqs.mober.user.User;
import pt.ua.tqs.mober.user.UserRepository;
import jakarta.persistence.EntityManager;

@Service
class ReservationService {
    record HubView(String identifier, String name) { }
    record ReservationView(Long id, String status, String bicycleFleetId, HubView hub,
                           Instant createdAt, Instant expiresAt) { }
    private final ReservationRepository reservations;
    private final BicycleRepository bicycles;
    private final UserRepository users;
    private final FleetProperties properties;
    private final Clock clock;
    private final EntityManager entityManager;

    ReservationService(ReservationRepository reservations, BicycleRepository bicycles, UserRepository users,
                       FleetProperties properties, Clock clock, EntityManager entityManager) {
        this.reservations = reservations;
        this.bicycles = bicycles;
        this.users = users;
        this.properties = properties;
        this.clock = clock;
        this.entityManager = entityManager;
    }

    @Transactional
    ReservationView create(Long userId, String fleetId) {
        User user = users.findByIdForUpdate(userId).orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED));
        if (reservations.findByActiveUserId(userId).isPresent()) {
            throw new ReservationConflict("ACTIVE_RESERVATION_EXISTS", "Já tens uma reserva ativa.");
        }
        Bicycle bike = bicycles.findByFleetIdForUpdate(fleetId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Bicicleta inexistente."));
        if (!bike.isEligibleForBooking(properties.minBatteryPercent())) {
            throw new ReservationConflict("BICYCLE_NOT_ELIGIBLE", "A bicicleta já não está elegível para reserva.");
        }
        Reservation reservation = new Reservation(user, bike, clock.instant());
        bike.setStatus(BicycleStatus.RESERVADA);
        return view(reservations.saveAndFlush(reservation));
    }

    @Transactional(readOnly = true)
    Optional<ReservationView> active(Long userId) {
        Instant now = clock.instant();
        return reservations.findByActiveUserId(userId).filter(r -> now.isBefore(r.getExpiresAt())).map(ReservationService::view);
    }

    @Transactional
    void expire(Long id) {
        Reservation candidate = reservations.findById(id).orElse(null);
        if (candidate == null) return;
        // Every operation that changes bicycle state takes the bicycle lock first.
        Bicycle bicycle = bicycles.findByFleetIdForUpdate(candidate.getBicycle().getFleetId()).orElseThrow();
        // Refresh after the lock: another worker may have expired this reservation while we waited.
        entityManager.refresh(candidate);
        if (!bicycle.hasPendingPickup()) candidate.expire(clock.instant());
    }

    private static ReservationView view(Reservation r) {
        return new ReservationView(r.getId(), r.getStatus().name(), r.getBicycle().getFleetId(),
                new HubView(r.getHub().getIdentifier(), r.getHub().getName()), r.getCreatedAt(), r.getExpiresAt());
    }
}
