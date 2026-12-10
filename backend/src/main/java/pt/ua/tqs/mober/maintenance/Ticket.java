package pt.ua.tqs.mober.maintenance;

import java.math.BigDecimal;
import java.time.Duration;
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

/** Ticket de manutenção de uma bicicleta (domain-model.md, secção 9). */
@Entity
@Table(name = "maintenance_ticket")
public class Ticket {

	static final int MAX_DESCRIPTION = 1000;

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@ManyToOne(fetch = FetchType.LAZY, optional = false)
	@JoinColumn(name = "bicycle_id", updatable = false)
	private Bicycle bicycle;

	/** Operador responsável; vazio enquanto o ticket está {@link TicketStatus#ABERTO}. */
	@ManyToOne(fetch = FetchType.LAZY)
	@JoinColumn(name = "assignee_id")
	private User assignee;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private TicketType type;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private TicketStatus status;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false, updatable = false)
	private TicketOrigin origin;

	@Column(nullable = false, length = MAX_DESCRIPTION)
	private String description;

	@Column(nullable = false, updatable = false)
	private Instant createdAt;

	@Column(nullable = false, updatable = false)
	private Instant dueAt;

	@Column
	private Instant closedAt;

	/** Estafeta que reportou a avaria; vazio nos tickets criados à mão. */
	@ManyToOne(fetch = FetchType.LAZY)
	@JoinColumn(name = "reporter_id", updatable = false)
	private User reporter;

	/** Onde estava a bicicleta quando a avaria foi reportada, se o telemóvel a soube dizer. */
	@Column(precision = 10, scale = 7, updatable = false)
	private BigDecimal latitude;

	@Column(precision = 10, scale = 7, updatable = false)
	private BigDecimal longitude;

	protected Ticket() {
		// exigido pelo JPA
	}

	Ticket(Bicycle bicycle, TicketType type, TicketOrigin origin, String description, Instant createdAt,
			Duration sla) {
		this.bicycle = bicycle;
		this.type = type;
		this.origin = origin;
		this.description = description;
		this.createdAt = createdAt;
		this.dueAt = createdAt.plus(sla);
		this.status = TicketStatus.ABERTO;
	}

	/** Ticket de avaria aberto pelo reporte de um estafeta (BR-EST08-07). */
	static Ticket reported(Bicycle bicycle, User reporter, String description, BigDecimal latitude,
			BigDecimal longitude, Instant createdAt, Duration sla) {
		Ticket ticket = new Ticket(bicycle, TicketType.AVARIA, TicketOrigin.REPORTE, description, createdAt, sla);
		ticket.reporter = reporter;
		ticket.latitude = latitude;
		ticket.longitude = longitude;
		return ticket;
	}

	/** Atribui ou reatribui: um ticket em curso tem sempre exatamente um responsável. */
	void assignTo(User operator) {
		if (isClosed()) {
			throw new IllegalStateException("Um ticket concluído não pode ser atribuído");
		}
		this.assignee = operator;
		this.status = TicketStatus.EM_CURSO;
	}

	/** Só regista a conclusão; o resto do fluxo (notas, bicicleta) é da US-OP-02. */
	void close(Instant when) {
		this.status = TicketStatus.CONCLUIDO;
		this.closedAt = when;
	}

	boolean isClosed() {
		return status == TicketStatus.CONCLUIDO;
	}

	/** O instante exato do prazo ainda o cumpre; o início da janela de risco já é risco. */
	SlaState slaState(Instant now, Duration riskWindow) {
		if (isClosed()) {
			return closedAt.isAfter(dueAt) ? SlaState.INCUMPRIDO : SlaState.CUMPRIDO;
		}
		if (now.isAfter(dueAt)) {
			return SlaState.ATRASADO;
		}
		return now.isBefore(dueAt.minus(riskWindow)) ? SlaState.DENTRO_DO_PRAZO : SlaState.EM_RISCO;
	}

	public Long getId() {
		return id;
	}

	public Bicycle getBicycle() {
		return bicycle;
	}

	public User getAssignee() {
		return assignee;
	}

	public TicketType getType() {
		return type;
	}

	public TicketStatus getStatus() {
		return status;
	}

	public TicketOrigin getOrigin() {
		return origin;
	}

	public String getDescription() {
		return description;
	}

	public Instant getCreatedAt() {
		return createdAt;
	}

	public Instant getDueAt() {
		return dueAt;
	}

	public Instant getClosedAt() {
		return closedAt;
	}

	public User getReporter() {
		return reporter;
	}

	public BigDecimal getLatitude() {
		return latitude;
	}

	public BigDecimal getLongitude() {
		return longitude;
	}
}
