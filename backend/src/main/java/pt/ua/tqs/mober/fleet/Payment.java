package pt.ua.tqs.mober.fleet;

import java.math.BigDecimal;
import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import pt.ua.tqs.mober.user.User;

@Entity
@Table(name = "payment")
class Payment {

    enum Type { RESERVATION_FEE, RIDE_CHARGE, RESERVATION_REFUND }
    enum Status { SUCCEEDED, FAILED }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(unique = true, length = 128)
    private String idempotencyKey;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false, updatable = false)
    private User user;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "usage_id")
    private Usage usage;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "reservation_id")
    private Reservation reservation;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Type type;

    @Column(nullable = false, precision = 10, scale = 2, updatable = false)
    private BigDecimal amount;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Status status;

    @Column(length = 250)
    private String failureReason;

    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    protected Payment() {
        // exigido pelo JPA
    }

    Payment(String idempotencyKey, User user, Usage usage, Reservation reservation,
            Type type, BigDecimal amount, Status status, String failureReason, Instant createdAt) {
        this.idempotencyKey = idempotencyKey;
        this.user = user;
        this.usage = usage;
        this.reservation = reservation;
        this.type = type;
        this.amount = amount;
        this.status = status;
        this.failureReason = failureReason;
        this.createdAt = createdAt;
    }

    Long getId() {
        return id;
    }

    String getIdempotencyKey() {
        return idempotencyKey;
    }

    User getUser() {
        return user;
    }

    Usage getUsage() {
        return usage;
    }

    Reservation getReservation() {
        return reservation;
    }

    void setReservation(Reservation reservation) {
        this.reservation = reservation;
    }

    Type getType() {
        return type;
    }

    BigDecimal getAmount() {
        return amount;
    }

    Status getStatus() {
        return status;
    }

    String getFailureReason() {
        return failureReason;
    }

    Instant getCreatedAt() {
        return createdAt;
    }
}
