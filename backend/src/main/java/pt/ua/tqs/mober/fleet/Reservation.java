package pt.ua.tqs.mober.fleet;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

import jakarta.persistence.*;
import pt.ua.tqs.mober.user.User;

@Entity
@Table(name = "reservation")
class Reservation {
    enum Status { ATIVA, EXPIRADA, LEVANTADA, CANCELADA }

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false) @JoinColumn(name = "user_id", nullable = false)
    private User user;
    @ManyToOne(fetch = FetchType.LAZY, optional = false) @JoinColumn(name = "bicycle_id", nullable = false)
    private Bicycle bicycle;
    @ManyToOne(fetch = FetchType.LAZY, optional = false) @JoinColumn(name = "hub_id", nullable = false)
    private Hub hub;
    @Enumerated(EnumType.STRING) @Column(nullable = false)
    private Status status;
    @Column(nullable = false, updatable = false) private Instant createdAt;
    @Column(nullable = false, updatable = false) private Instant expiresAt;
    // Nullable unique keys retain history while enforcing uniqueness for active reservations.
    @Column(unique = true) private Long activeUserId;
    @Column(unique = true) private Long activeBicycleId;
    @Column(length = 64) private String depositOperationKey;
    @Column(precision = 10, scale = 2) private BigDecimal reservationFeeAmount;
    // Aceite pelo estafeta ao reservar e fixo enquanto a reserva estiver ativa (BR-ADM04-03)
    @Column(nullable = false, updatable = false, precision = 11, scale = 3) private BigDecimal pricePerKm;

    protected Reservation() { }

    Reservation(User user, Bicycle bicycle, Instant now, BigDecimal pricePerKm) {
        this.pricePerKm = Objects.requireNonNull(pricePerKm, "pricePerKm");
        this.user = user;
        this.bicycle = bicycle;
        this.hub = bicycle.getCurrentHub();
        this.createdAt = now;
        this.expiresAt = now.plus(Duration.ofMinutes(30));
        this.status = Status.ATIVA;
        this.activeUserId = user.getId();
        this.activeBicycleId = bicycle.getId();
    }

    void expire(Instant now) {
        if (status == Status.ATIVA && !now.isBefore(expiresAt)) {
            status = Status.EXPIRADA;
            activeUserId = null;
            activeBicycleId = null;
            if (bicycle.getStatus() == BicycleStatus.RESERVADA) bicycle.setStatus(BicycleStatus.DISPONIVEL);
        }
    }

    void pickUp() {
        if (status != Status.ATIVA) throw new IllegalStateException("A reserva não está ativa.");
        status = Status.LEVANTADA;
        activeUserId = null;
        activeBicycleId = null;
    }

    /** A bicicleta avariou antes do levantamento: volta a DISPONIVEL e quem chama impede-a de ser usada. */
    void cancel() {
        if (status != Status.ATIVA) throw new IllegalStateException("A reserva não está ativa.");
        status = Status.CANCELADA;
        activeUserId = null;
        activeBicycleId = null;
        bicycle.setStatus(BicycleStatus.DISPONIVEL);
    }

    Long getId() { return id; }
    User getUser() { return user; }
    Bicycle getBicycle() { return bicycle; }
    Hub getHub() { return hub; }
    Status getStatus() { return status; }
    Instant getCreatedAt() { return createdAt; }
    Instant getExpiresAt() { return expiresAt; }
    String getDepositOperationKey() { return depositOperationKey; }
    void setDepositOperationKey(String depositOperationKey) { this.depositOperationKey = depositOperationKey; }
    BigDecimal getPricePerKm() { return pricePerKm; }
    BigDecimal getReservationFeeAmount() { return reservationFeeAmount; }
    void setReservationFeeAmount(BigDecimal reservationFeeAmount) { this.reservationFeeAmount = reservationFeeAmount; }
}
