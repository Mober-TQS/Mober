package pt.ua.tqs.mober.fleet;

import java.time.Instant;
import java.time.Duration;
import java.math.BigDecimal;
import jakarta.persistence.*;
import pt.ua.tqs.mober.user.User;

/** Utilização contínua; os períodos identificam as bicicletas usadas ao longo da utilização. */
@Entity
@Table(name = "ride")
class Ride {
    enum Status { ATIVA, CONCLUIDA }

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false, updatable = false)
    private User user;
    @Enumerated(EnumType.STRING) @Column(nullable = false)
    private Status status;
    @Column(nullable = false, updatable = false)
    private Instant startedAt;
    private Instant endedAt;
    @Column(precision = 10, scale = 2) private BigDecimal pricePerKm;
    @Column(precision = 10, scale = 2) private BigDecimal lateFeePerHour;
    private Instant returnDeadline;
    @Column(unique = true)
    private Long activeUserId;

    protected Ride() { }

    Ride(User user, Instant startedAt) {
        this(user, startedAt, new BigDecimal("0.07"), new BigDecimal("2.00"));
    }

    Ride(User user, Instant startedAt, BigDecimal pricePerKm, BigDecimal lateFeePerHour) {
        this.user = user;
        this.startedAt = startedAt;
        this.pricePerKm = pricePerKm;
        this.lateFeePerHour = lateFeePerHour;
        this.returnDeadline = startedAt.plus(Duration.ofHours(10));
        this.status = Status.ATIVA;
        this.activeUserId = user.getId();
    }

    Long getId() { return id; }
    Instant getStartedAt() { return startedAt; }
}
