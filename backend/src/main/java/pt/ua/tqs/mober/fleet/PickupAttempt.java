package pt.ua.tqs.mober.fleet;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import jakarta.persistence.*;
import pt.ua.tqs.mober.user.User;

/** Estado durável de uma tentativa; uma resposta desconhecida exige reconciliação. */
@Entity
@Table(name = "pickup_attempt")
class PickupAttempt {
    enum Status { PREPARADA, CAUCAO_AUTORIZADA, DESBLOQUEIO_PENDENTE,
        RECONCILIACAO_PENDENTE, REVISAO_MANUAL, RECUSA_CONFIRMADA, DESBLOQUEIO_CONFIRMADO, CONCLUIDA, RECUSADA }

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) private Long id;
    @Column(nullable = false, unique = true, updatable = false, length = 36) private String requestKey;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false, updatable = false) private User user;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "bicycle_id", nullable = false, updatable = false) private Bicycle bicycle;
    @Enumerated(EnumType.STRING) @Column(nullable = false) private Status status;
    @Column(nullable = false, updatable = false) private Instant createdAt;
    @Column(unique = true) private Long pendingUserId;
    @Column(unique = true) private Long pendingBicycleId;
    @Column(length = 36) private String commandId;
    @Column(length = 36) private String previousCommandId;
    @Column(length = 200) private String reason;
    private Boolean hadUncertainOutcome;
    private Instant commandLeaseUntil;
    private Instant nextRecoveryAt;
    @Column(length = 64) private String depositOperationKey;
    @ManyToOne(fetch = FetchType.LAZY) @JoinColumn(name = "usage_id") private Usage ride;
    // Aceites no pedido de levantamento e fixos até ao fim da viagem (BR-ADM04-03)
    @Column(nullable = false, updatable = false, precision = 11, scale = 3) private BigDecimal pricePerKm;
    @Column(nullable = false, updatable = false, precision = 10, scale = 2) private BigDecimal depositAmount;

    protected PickupAttempt() { }

    PickupAttempt(UUID requestKey, User user, Bicycle bicycle, Instant createdAt,
            BigDecimal pricePerKm, BigDecimal depositAmount) {
        if (requestKey == null || user == null || user.getId() == null || bicycle == null
                || bicycle.getId() == null || createdAt == null) {
            throw new IllegalArgumentException("Dados de levantamento inválidos.");
        }
        this.pricePerKm = Objects.requireNonNull(pricePerKm, "pricePerKm");
        this.depositAmount = Objects.requireNonNull(depositAmount, "depositAmount");
        this.requestKey = requestKey.toString();
        this.user = user;
        this.bicycle = bicycle;
        this.createdAt = createdAt;
        this.status = Status.PREPARADA;
        this.pendingUserId = user.getId();
        this.pendingBicycleId = bicycle.getId();
    }

    boolean matches(Long userId, Long bicycleId) {
        return Objects.equals(user.getId(), userId) && Objects.equals(bicycle.getId(), bicycleId);
    }

    /** A caução autorizada na reserva passa para a tentativa: não se autoriza outra. */
    void keepReservationDeposit(String reservationDepositKey) {
        require(Status.PREPARADA);
        this.depositOperationKey = Objects.requireNonNull(reservationDepositKey);
    }

    void depositAuthorized() {
        depositAuthorized(requestKey);
    }

    void depositAuthorized(String depositOperationKey) {
        require(Status.PREPARADA);
        this.depositOperationKey = depositOperationKey;
        status = Status.CAUCAO_AUTORIZADA;
    }

    void beginUnlock(UUID command) {
        if (status != Status.CAUCAO_AUTORIZADA && status != Status.RECONCILIACAO_PENDENTE) {
            throw new IllegalStateException("A tentativa não permite iniciar o desbloqueio.");
        }
        if (command == null || command.toString().equals(commandId)) {
            throw new IllegalArgumentException("O comando deve ter um novo identificador.");
        }
        if (status == Status.RECONCILIACAO_PENDENTE) {
            previousCommandId = commandId;
            hadUncertainOutcome = true;
        }
        commandId = command.toString();
        status = Status.DESBLOQUEIO_PENDENTE;
        reason = null;
    }

    void unlockResult(UUID command, MqttUnlockAdapter.Result result) {
        require(Status.DESBLOQUEIO_PENDENTE);
        if (command == null || !command.toString().equals(commandId) || result == null) {
            throw new IllegalArgumentException("A resposta não corresponde ao comando pendente.");
        }
        reason = result.reason() == null ? null : result.reason().substring(0, Math.min(200, result.reason().length()));
        if (result.status() == MqttUnlockAdapter.Status.UNKNOWN || result.status() == MqttUnlockAdapter.Status.FAILED) {
            hadUncertainOutcome = true;
        }
        status = switch (result.status()) {
            case COMPLETED -> Status.DESBLOQUEIO_CONFIRMADO;
            case UNKNOWN -> Status.RECONCILIACAO_PENDENTE;
            case FAILED -> Status.RECONCILIACAO_PENDENTE;
            case REJECTED -> Boolean.TRUE.equals(hadUncertainOutcome) ? Status.RECONCILIACAO_PENDENTE : Status.RECUSA_CONFIRMADA;
        };
    }

    void complete(Usage ride) {
        require(Status.DESBLOQUEIO_CONFIRMADO);
        this.ride = Objects.requireNonNull(ride);
        status = Status.CONCLUIDA;
        clearPending();
    }

    /** Só após confirmação de que não houve desbloqueio e libertação da caução. */
    void refuseAfterCompensation() {
        require(Status.RECUSA_CONFIRMADA);
        status = Status.RECUSADA;
        clearPending();
    }

    /** Liberta uma preparação abandonada antes de autorizar a caução. */
    void expirePreparation() {
        require(Status.PREPARADA);
        status = Status.RECUSADA;
        clearPending();
    }

    private void clearPending() { pendingUserId = null; pendingBicycleId = null; }
    private void require(Status expected) {
        if (status != expected) throw new IllegalStateException("Transição de levantamento inválida.");
    }
    String getRequestKey() { return requestKey; }
    Status getStatus() { return status; }
    Instant getCreatedAt() { return createdAt; }
    Long getPendingUserId() { return pendingUserId; }
    Long getPendingBicycleId() { return pendingBicycleId; }
    String getCommandId() { return commandId; }
    String getPreviousCommandId() { return previousCommandId; }
    Instant getCommandLeaseUntil() { return commandLeaseUntil; }
    void setCommandLeaseUntil(Instant expiry) { commandLeaseUntil = Objects.requireNonNull(expiry); }
    void abandonExpiredCommand(Instant now) {
        require(Status.DESBLOQUEIO_PENDENTE);
        if (commandLeaseUntil == null || now.isBefore(commandLeaseUntil)) {
            throw new IllegalStateException("O comando ainda está sob concessão ou não tem prazo seguro.");
        }
        hadUncertainOutcome = true;
        status = Status.RECONCILIACAO_PENDENTE;
    }
    void requireManualReview() {
        require(Status.RECONCILIACAO_PENDENTE);
        status = Status.REVISAO_MANUAL;
    }

    void confirmSecured() {
        require(Status.REVISAO_MANUAL);
        status = Status.RECUSA_CONFIRMADA;
    }

    boolean recoveryDue(Instant now) {
        return recoveryDue(now, Instant.MIN);
    }

    boolean recoveryDue(Instant now, Instant preparationCutoff) {
        if (nextRecoveryAt != null && now.isBefore(nextRecoveryAt)) return false;
        return switch (status) {
            case PREPARADA -> !createdAt.isAfter(preparationCutoff);
            case DESBLOQUEIO_PENDENTE, RECONCILIACAO_PENDENTE ->
                    commandLeaseUntil != null && !now.isBefore(commandLeaseUntil);
            case DESBLOQUEIO_CONFIRMADO, RECUSA_CONFIRMADA -> true;
            default -> false;
        };
    }
    void deferRecoveryUntil(Instant next) { nextRecoveryAt = Objects.requireNonNull(next); }
    Long getUserId() { return user.getId(); }
    User getUser() { return user; }
    String getBicycleFleetId() { return bicycle.getFleetId(); }
    Bicycle getBicycle() { return bicycle; }
    String getDepositOperationKey() { return depositOperationKey; }
    BigDecimal getPricePerKm() { return pricePerKm; }
    BigDecimal getDepositAmount() { return depositAmount; }
    Usage getRide() { return ride; }
}
