package pt.ua.tqs.mober.fleet;

import java.math.BigDecimal;
import java.time.Instant;
import jakarta.persistence.*;
import pt.ua.tqs.mober.user.User;

/** Registo de uma autorização simulada, sem dados de cartão. */
@Entity
@Table(name = "deposit_authorization")
class DepositAuthorization {
    enum Status { AUTHORIZED, RELEASED }

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(nullable = false, unique = true, updatable = false, length = 64)
    private String operationKey;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false, updatable = false)
    private User user;
    @Column(nullable = false, precision = 10, scale = 2, updatable = false)
    private BigDecimal amount;
    @Enumerated(EnumType.STRING) @Column(nullable = false)
    private Status status;
    @Column(nullable = false, updatable = false)
    private Instant authorizedAt;
    private Instant releasedAt;

    protected DepositAuthorization() { }

    DepositAuthorization(String operationKey, User user, BigDecimal amount, Instant now) {
        this.operationKey = operationKey;
        this.user = user;
        this.amount = amount;
        this.authorizedAt = now;
        this.status = Status.AUTHORIZED;
    }

    boolean matches(Long userId, BigDecimal requestedAmount) {
        return user.getId().equals(userId) && amount.compareTo(requestedAmount) == 0;
    }

    void release(Instant now) {
        if (status == Status.AUTHORIZED) {
            status = Status.RELEASED;
            releasedAt = now;
        }
    }

    Status getStatus() { return status; }
    String getOperationKey() { return operationKey; }
    Instant getReleasedAt() { return releasedAt; }
}
