package pt.ua.tqs.mober.maintenance;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import pt.ua.tqs.mober.fleet.Bicycle;
import pt.ua.tqs.mober.fleet.BicycleMaintenance;
import pt.ua.tqs.mober.fleet.BicycleStatus;
import pt.ua.tqs.mober.fleet.Hub;
import pt.ua.tqs.mober.user.Role;
import pt.ua.tqs.mober.user.User;
import pt.ua.tqs.mober.user.UserRepository;

/** Supervisão de tickets pelo administrador (US-ADM-02): consulta, criação manual e atribuição. */
@Service
class TicketService {

	record Assignee(Long id, String name) {
	}

	record Reporter(Long id, String name) {
	}

	/**
	 * O hub é o atual da bicicleta: fica vazio se ela estiver fora de um hub. Quem reportou e a localização só existem
	 * nos tickets que nasceram de um reporte.
	 */
	record TicketView(Long id, String fleetId, BicycleStatus bicycleStatus, String hubName, TicketType type,
			TicketStatus status, TicketOrigin origin, String description, Instant createdAt, Instant dueAt,
			Instant closedAt, SlaState sla, Assignee assignee, Reporter reporter, BigDecimal latitude,
			BigDecimal longitude) {
	}

	/** Os tickets por concluir aparecem primeiro, do prazo mais próximo para o mais distante. */
	private static final Comparator<Ticket> MOST_PRESSING_FIRST = Comparator.comparing(Ticket::isClosed)
			.thenComparing(Ticket::getDueAt)
			.thenComparing(Ticket::getId);

	private final TicketRepository tickets;
	private final BicycleMaintenance bicycles;
	private final UserRepository users;
	private final TicketProperties properties;
	private final Clock clock;

	TicketService(TicketRepository tickets, BicycleMaintenance bicycles, UserRepository users,
			TicketProperties properties, Clock clock) {
		this.tickets = tickets;
		this.bicycles = bicycles;
		this.users = users;
		this.properties = properties;
		this.clock = clock;
	}

	/** Os filtros nulos não são aplicados. */
	@Transactional(readOnly = true)
	List<TicketView> list(TicketStatus status, SlaState sla) {
		Instant now = clock.instant();
		return tickets.findAllWithDetails().stream()
				.sorted(MOST_PRESSING_FIRST)
				.map(ticket -> view(ticket, now))
				.filter(ticket -> status == null || ticket.status() == status)
				.filter(ticket -> sla == null || ticket.sla() == sla)
				.toList();
	}

	/**
	 * Cria um ticket à mão (BR-MAN-01 a BR-MAN-04). A bicicleta fica bloqueada até ao fim da transação, por isso
	 * dois pedidos simultâneos não criam tickets repetidos e o estado verificado não muda entretanto.
	 */
	@Transactional
	TicketView create(String fleetId, TicketType type, String description) {
		if (type == TicketType.RECOLHA_NAO_DEVOLVIDA) {
			throw new TicketException.InvalidRequest("Um ticket de recolha exige um período de uso, que ainda não existe");
		}
		Bicycle bicycle = bicycles.lock(fleetId)
				.orElseThrow(() -> new TicketException.NotFound("Bicicleta não encontrada"));
		BicycleStatus state = bicycle.getStatus();
		if (state != BicycleStatus.DISPONIVEL && state != BicycleStatus.MANUTENCAO) {
			throw new TicketException.Conflict(
					"Só se criam tickets para bicicletas DISPONIVEL ou MANUTENCAO; esta está %s".formatted(state));
		}
		if (tickets.existsByBicycleAndTypeAndStatusNot(bicycle, type, TicketStatus.CONCLUIDO)) {
			throw new TicketException.Conflict("A bicicleta já tem um ticket deste tipo por concluir");
		}
		if (type.blocksBicycle()) {
			bicycles.blockForFault(bicycle);
		}
		Instant now = clock.instant();
		Ticket ticket = tickets.save(new Ticket(bicycle, type, TicketOrigin.MANUAL, description.strip(), now,
				properties.sla()));
		return view(ticket, now);
	}

	/** Atribui ou reatribui um ticket por concluir a um operador ativo (BR-MAN-06). */
	@Transactional
	TicketView assign(Long ticketId, Long operatorId) {
		return assignLocked(ticketId, operatorId, false);
	}

	/** O operador autenticado assume um ticket ainda aberto para a sua rota (BR-MAN-09, BR-MAN-10). */
	@Transactional
	TicketView claim(Long ticketId, Long operatorId) {
		return assignLocked(ticketId, operatorId, true);
	}

	private TicketView assignLocked(Long ticketId, Long operatorId, boolean requireOpen) {
		Ticket ticket = tickets.findByIdForUpdate(ticketId)
				.orElseThrow(() -> new TicketException.NotFound("Ticket não encontrado"));
		if (ticket.isClosed()) {
			throw new TicketException.Conflict("O ticket já está concluído");
		}
		if (requireOpen && ticket.getStatus() != TicketStatus.ABERTO) {
			throw new TicketException.Conflict("O ticket já foi assumido por outro operador");
		}
		User operator = users.findById(operatorId)
				.orElseThrow(() -> new TicketException.NotFound("Operador não encontrado"));
		if (operator.getRole() != Role.OPERATOR || operator.isSuspended()) {
			throw new TicketException.Conflict("Só se atribuem tickets a operadores com a conta ativa");
		}
		ticket.assignTo(operator);
		return view(ticket, clock.instant());
	}

	private TicketView view(Ticket ticket, Instant now) {
		Bicycle bicycle = ticket.getBicycle();
		Hub hub = bicycle.getCurrentHub();
		User assignee = ticket.getAssignee();
		FaultReport report = ticket.getFaultReport();
		User reporter = report == null ? null : report.getReporter();
		return new TicketView(ticket.getId(), bicycle.getFleetId(), bicycle.getStatus(),
				hub == null ? null : hub.getName(), ticket.getType(), ticket.getStatus(), ticket.getOrigin(),
				ticket.getDescription(), ticket.getCreatedAt(), ticket.getDueAt(), ticket.getClosedAt(),
				ticket.slaState(now, properties.riskWindow()),
				assignee == null ? null : new Assignee(assignee.getId(), assignee.getName()),
				reporter == null ? null : new Reporter(reporter.getId(), reporter.getName()),
				report == null ? null : report.getLatitude(), report == null ? null : report.getLongitude());
	}
}
