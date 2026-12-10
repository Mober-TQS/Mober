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

import pt.ua.tqs.mober.user.User;

/** Viagem: o tempo em que um estafeta tem uma bicicleta levantada (BR-EST08-02). */
@Entity
@Table(name = "ride")
class Ride {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@ManyToOne(fetch = FetchType.LAZY, optional = false)
	@JoinColumn(name = "user_id", nullable = false, updatable = false)
	private User user;

	@ManyToOne(fetch = FetchType.LAZY, optional = false)
	@JoinColumn(name = "bicycle_id", nullable = false, updatable = false)
	private Bicycle bicycle;

	/** Cada reserva dá origem, no máximo, a uma viagem. */
	@OneToOne(fetch = FetchType.LAZY, optional = false)
	@JoinColumn(name = "reservation_id", nullable = false, updatable = false, unique = true)
	private Reservation reservation;

	@ManyToOne(fetch = FetchType.LAZY, optional = false)
	@JoinColumn(name = "start_hub_id", nullable = false, updatable = false)
	private Hub startHub;

	@Column(nullable = false, updatable = false)
	private Instant startedAt;

	/** Vazio enquanto a viagem está aberta. */
	@Column
	private Instant endedAt;

	// Só preenchidos com a viagem aberta: o unique garante uma por estafeta e por bicicleta (BR-EST08-03)
	@Column(unique = true)
	private Long activeUserId;

	@Column(unique = true)
	private Long activeBicycleId;

	protected Ride() {
		// exigido pelo JPA
	}

	Ride(User user, Bicycle bicycle, Reservation reservation, Hub startHub, Instant startedAt) {
		this.user = user;
		this.bicycle = bicycle;
		this.reservation = reservation;
		this.startHub = startHub;
		this.startedAt = startedAt;
		this.activeUserId = user.getId();
		this.activeBicycleId = bicycle.getId();
	}

	/** Fecha a viagem: o estafeta e a bicicleta ficam livres para outra. */
	void end(Instant when) {
		this.endedAt = when;
		this.activeUserId = null;
		this.activeBicycleId = null;
	}

	Long getId() {
		return id;
	}

	Bicycle getBicycle() {
		return bicycle;
	}

	Hub getStartHub() {
		return startHub;
	}

	Instant getStartedAt() {
		return startedAt;
	}

	Instant getEndedAt() {
		return endedAt;
	}
}
