package pt.ua.tqs.mober.fleet;

import java.time.Duration;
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

/**
 * Utilização: o serviço de um estafeta, do primeiro levantamento até ao encerramento (domain-model.md, secção 5).
 * As bicicletas que usa durante esse serviço ficam nos {@link UsagePeriod períodos de uso}.
 */
@Entity
@Table(name = "usage")
class Usage {

	enum Status { ATIVA, CONCLUIDA }

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@ManyToOne(fetch = FetchType.LAZY, optional = false)
	@JoinColumn(name = "user_id", nullable = false, updatable = false)
	private User user;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private Status status;

	@Column(nullable = false, updatable = false)
	private Instant startedAt;

	/** Prazo de devolução, fixado no início: mudar a configuração não altera as utilizações já começadas. */
	@Column(nullable = false, updatable = false)
	private Instant returnDueAt;

	@Column(precision = 10, scale = 2) private BigDecimal pricePerKm;
	@Column(precision = 10, scale = 2) private BigDecimal lateFeePerHour;
	@Column(precision = 10, scale = 2) private BigDecimal reservationFeePaid;
	@Column(precision = 10, scale = 2) private BigDecimal lateFeeAmount;
	@Column(precision = 10, scale = 2) private BigDecimal totalCost;
	@Column(length = 64) private String depositOperationKey;
	@Column(unique = true, length = 128) private String returnIdempotencyKey;

	/** Vazio enquanto a utilização está ativa. */
	@Column
	private Instant endedAt;

	/** Só preenchido com a utilização ativa: o unique garante uma por estafeta (BR-EST08-03). */
	@Column(unique = true)
	private Long activeUserId;

	protected Usage() {
		// exigido pelo JPA
	}

	Usage(User user, Instant startedAt, Duration maxDuration) {
		this(user, startedAt, maxDuration, new BigDecimal("0.07"), new BigDecimal("2.00"));
	}

	Usage(User user, Instant startedAt, Duration maxDuration, BigDecimal pricePerKm, BigDecimal lateFeePerHour) {
		this(user, startedAt, maxDuration, pricePerKm, lateFeePerHour, BigDecimal.ZERO, null);
	}

	Usage(User user, Instant startedAt, Duration maxDuration, BigDecimal pricePerKm, BigDecimal lateFeePerHour,
			BigDecimal reservationFeePaid, String depositOperationKey) {
		this.pricePerKm = pricePerKm;
		this.lateFeePerHour = lateFeePerHour;
		this.reservationFeePaid = reservationFeePaid != null ? reservationFeePaid : BigDecimal.ZERO;
		this.depositOperationKey = depositOperationKey;
		this.user = user;
		this.status = Status.ATIVA;
		this.startedAt = startedAt;
		this.returnDueAt = startedAt.plus(maxDuration);
		this.activeUserId = user.getId();
	}

	/** Encerra o serviço: o estado e a hora de fim mudam sempre juntos. */
	void end(Instant when) {
		end(when, null, null, null);
	}

	void end(Instant when, BigDecimal lateFeeAmount, BigDecimal totalCost, String returnIdempotencyKey) {
		this.status = Status.CONCLUIDA;
		this.endedAt = when;
		this.activeUserId = null;
		this.lateFeeAmount = lateFeeAmount;
		this.totalCost = totalCost;
		this.returnIdempotencyKey = returnIdempotencyKey;
	}

	Long getId() {
		return id;
	}

	User getUser() {
		return user;
	}

	Status getStatus() {
		return status;
	}

	Instant getStartedAt() {
		return startedAt;
	}

	Instant getReturnDueAt() {
		return returnDueAt;
	}

	Instant getEndedAt() {
		return endedAt;
	}

	BigDecimal getPricePerKm() {
		return pricePerKm;
	}

	BigDecimal getLateFeePerHour() {
		return lateFeePerHour;
	}

	BigDecimal getReservationFeePaid() {
		return reservationFeePaid;
	}

	BigDecimal getLateFeeAmount() {
		return lateFeeAmount;
	}

	BigDecimal getTotalCost() {
		return totalCost;
	}

	String getDepositOperationKey() {
		return depositOperationKey;
	}

	String getReturnIdempotencyKey() {
		return returnIdempotencyKey;
	}
}
