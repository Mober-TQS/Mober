package pt.ua.tqs.mober.maintenance;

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

import pt.ua.tqs.mober.fleet.Bicycle;
import pt.ua.tqs.mober.user.User;

/**
 * Reporte de avaria: o que o estafeta comunicou, tal como o comunicou (domain-model.md, secção 8). Nunca muda; o
 * trabalho do operador acontece no {@link Ticket} que dele nasce.
 */
@Entity
@Table(name = "fault_report")
class FaultReport {

	/** Por agora só se grava AVARIA; ACIDENTE já existe para a restrição da base de dados o aceitar. */
	enum Type { AVARIA, ACIDENTE }

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false, updatable = false)
	private Type type;

	@ManyToOne(fetch = FetchType.LAZY, optional = false)
	@JoinColumn(name = "bicycle_id", nullable = false, updatable = false)
	private Bicycle bicycle;

	@ManyToOne(fetch = FetchType.LAZY, optional = false)
	@JoinColumn(name = "user_id", nullable = false, updatable = false)
	private User reporter;

	@Column(nullable = false, updatable = false, length = Ticket.MAX_DESCRIPTION)
	private String description;

	/** Onde estava a bicicleta, se o telemóvel o soube dizer (BR-EST08-05). */
	@Column(precision = 10, scale = 7, updatable = false)
	private BigDecimal latitude;

	@Column(precision = 10, scale = 7, updatable = false)
	private BigDecimal longitude;

	@Column(nullable = false, updatable = false)
	private Instant createdAt;

	protected FaultReport() {
		// exigido pelo JPA
	}

	FaultReport(Type type, Bicycle bicycle, User reporter, String description, BigDecimal latitude,
			BigDecimal longitude, Instant createdAt) {
		this.type = type;
		this.bicycle = bicycle;
		this.reporter = reporter;
		this.description = description;
		this.latitude = latitude;
		this.longitude = longitude;
		this.createdAt = createdAt;
	}

	Type getType() {
		return type;
	}

	Bicycle getBicycle() {
		return bicycle;
	}

	User getReporter() {
		return reporter;
	}

	String getDescription() {
		return description;
	}

	BigDecimal getLatitude() {
		return latitude;
	}

	BigDecimal getLongitude() {
		return longitude;
	}

	Instant getCreatedAt() {
		return createdAt;
	}
}
