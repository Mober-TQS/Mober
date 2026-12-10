package pt.ua.tqs.mober.fleet;

import java.time.Instant;
import jakarta.persistence.*;

/** Um período aberto associa uma bicicleta à utilização, permitindo trocas futuras. */
@Entity
@Table(name = "ride_period")
class RidePeriod {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "ride_id", nullable = false, updatable = false)
    private Ride ride;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "bicycle_id", nullable = false, updatable = false)
    private Bicycle bicycle;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "pickup_hub_id", nullable = false, updatable = false)
    private Hub pickupHub;
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "reservation_id", unique = true)
    private Reservation reservation;
    @Column(nullable = false, updatable = false)
    private Instant startedAt;
    private Instant endedAt;
    @Column(unique = true) private Long activeRideId;
    @Column(unique = true) private Long activeBicycleId;

    protected RidePeriod() { }

    RidePeriod(Ride ride, Bicycle bicycle, Hub pickupHub, Instant startedAt) {
        this(ride, bicycle, pickupHub, startedAt, null);
    }

    RidePeriod(Ride ride, Bicycle bicycle, Hub pickupHub, Instant startedAt, Reservation reservation) {
        this.ride = ride;
        this.bicycle = bicycle;
        this.pickupHub = pickupHub;
        this.startedAt = startedAt;
        this.reservation = reservation;
        this.activeRideId = ride.getId();
        this.activeBicycleId = bicycle.getId();
    }

    Bicycle getBicycle() { return bicycle; }
    Instant getStartedAt() { return startedAt; }
}
