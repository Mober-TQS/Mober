package pt.ua.tqs.mober.maintenance;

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
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;
import pt.ua.tqs.mober.fleet.Bicycle;
import pt.ua.tqs.mober.fleet.UsagePeriod;
import pt.ua.tqs.mober.user.User;

/** Ticket de manutenção de uma bicicleta (domain-model.md, secção 9). */
@Entity
@Table(name = "maintenance_ticket")
public class Ticket {

	static final int MAX_DESCRIPTION = 1000;

	static final int MAX_RESOLUTION_NOTES = 1000;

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

	@Column(nullable = false, columnDefinition = "integer default 0")
	private int descriptionVersion;

	/** Uma nova ocorrência do mesmo problema também exige confirmação do operador. */
	void confirmAgain() {
		descriptionVersion++;
	}

	int descriptionVersion() {
		return descriptionVersion;
	}

	@Column(nullable = false, updatable = false)
	private Instant createdAt;

	@Column(nullable = false, updatable = false)
	private Instant dueAt;

	@Column
	private Instant closedAt;

	/** O que o operador fez para reparar a bicicleta; vazio enquanto o ticket não está concluído. */
	@Column(length = MAX_RESOLUTION_NOTES)
	private String resolutionNotes;

	/** Reporte que deu origem ao ticket; vazio nos tickets criados à mão. */
	@OneToOne(fetch = FetchType.LAZY)
	@JoinColumn(name = "fault_report_id", unique = true, updatable = false)
	private FaultReport faultReport;

	/** Período de uso em que a avaria aconteceu; vazio nos tickets criados à mão. */
	@ManyToOne(fetch = FetchType.LAZY)
	@JoinColumn(name = "usage_period_id", updatable = false)
	private UsagePeriod usagePeriod;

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

	/** Ticket que nasce de um reporte, com o mesmo tipo, bicicleta e descrição (BR-EST08-07). */
	static Ticket reported(FaultReport report, UsagePeriod period, Duration sla) {
		Ticket ticket = new Ticket(report.getBicycle(), TicketType.valueOf(report.getType().name()),
				TicketOrigin.REPORTE, report.getDescription(), report.getCreatedAt(), sla);
		ticket.faultReport = report;
		ticket.usagePeriod = period;
		return ticket;
	}

	/** Ticket de uma avaria comunicada pela bicicleta; sem período se ela não estava em viagem (SCRUM-300). */
	static Ticket detected(Bicycle bicycle, UsagePeriod period, String description, Instant createdAt, Duration sla) {
		Ticket ticket = new Ticket(bicycle, TicketType.AVARIA, TicketOrigin.TELEMETRIA, description, createdAt, sla);
		ticket.usagePeriod = period;
		return ticket;
	}

	/** Junta outra avaria à descrição, se ainda não estiver lá. Falso se não couber. */
	boolean addToDescription(String problem) {
		if (description.contains(problem)) {
			return true;
		}
		String extended = description + "\nTambém: " + problem;
		if (extended.length() > MAX_DESCRIPTION) {
			return false;
		}
		this.description = extended;
		descriptionVersion++;
		return true;
	}

	/** Atribui ou reatribui: um ticket em curso tem sempre exatamente um responsável. */
	void assignTo(User operator) {
		if (isClosed()) {
			throw new IllegalStateException("Um ticket concluído não pode ser atribuído");
		}
		this.assignee = operator;
		this.status = TicketStatus.EM_CURSO;
	}

	/** Regista a reparação e conclui o ticket, que tem de estar em curso (BR-MAN-12, BR-MAN-13). */
	void resolve(String notes, Instant when) {
		if (status != TicketStatus.EM_CURSO) {
			throw new IllegalStateException("Só um ticket em curso pode ser fechado");
		}
		this.resolutionNotes = notes;
		close(when);
	}

	/** Só regista a conclusão: o estado e a data. */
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

	public String getResolutionNotes() {
		return resolutionNotes;
	}

	FaultReport getFaultReport() {
		return faultReport;
	}

	UsagePeriod getUsagePeriod() {
		return usagePeriod;
	}
}
