package pt.ua.tqs.mober.fleet;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;

/**
 * Período de uso: o tempo em que uma bicicleta concreta esteve com o estafeta, dentro de uma utilização
 * (domain-model.md, secção 6). É pública só para os tickets a poderem referir.
 */
@Entity
@Table(name = "usage_period")
public class UsagePeriod {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@ManyToOne(fetch = FetchType.LAZY, optional = false)
	@JoinColumn(name = "usage_id", nullable = false, updatable = false)
	private Usage usage;

	@ManyToOne(fetch = FetchType.LAZY, optional = false)
	@JoinColumn(name = "bicycle_id", nullable = false, updatable = false)
	private Bicycle bicycle;

	/** Opcional no modelo, que prevê levantamentos sem reserva; cada reserva dá origem a um período, no máximo. */
	@OneToOne(fetch = FetchType.LAZY)
	@JoinColumn(name = "reservation_id", updatable = false, unique = true)
	private Reservation reservation;

	@ManyToOne(fetch = FetchType.LAZY, optional = false)
	@JoinColumn(name = "pickup_hub_id", nullable = false, updatable = false)
	private Hub pickupHub;

	@Column(nullable = false, updatable = false)
	private Instant startedAt;

	/** Vazio enquanto o período está aberto. */
	@Column
	private Instant endedAt;

	// Só preenchidos com o período aberto: o unique garante um por bicicleta e um por utilização (BR-EST08-03)
	@Column(unique = true)
	private Long activeBicycleId;

	@Column(unique = true)
	private Long activeUsageId;

	protected UsagePeriod() {
		// exigido pelo JPA
	}

	UsagePeriod(Usage usage, Bicycle bicycle, Reservation reservation, Hub pickupHub, Instant startedAt) {
		this.usage = usage;
		this.bicycle = bicycle;
		this.reservation = reservation;
		this.pickupHub = pickupHub;
		this.startedAt = startedAt;
		this.activeBicycleId = bicycle.getId();
		this.activeUsageId = usage.getId();
	}

	/** Fecha o período: a bicicleta fica livre para outro. */
	void end(Instant when) {
		this.endedAt = when;
		this.activeBicycleId = null;
		this.activeUsageId = null;
	}

	public Long getId() {
		return id;
	}

	Usage getUsage() {
		return usage;
	}

	Bicycle getBicycle() {
		return bicycle;
	}

	Reservation getReservation() {
		return reservation;
	}

	Hub getPickupHub() {
		return pickupHub;
	}

	Instant getStartedAt() {
		return startedAt;
	}

	Instant getEndedAt() {
		return endedAt;
	}
}
