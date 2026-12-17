package pt.ua.tqs.mober.maintenance;

import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import pt.ua.tqs.mober.fleet.Bicycle;
import pt.ua.tqs.mober.fleet.BicycleMaintenance;
import pt.ua.tqs.mober.fleet.BicycleStatus;
import pt.ua.tqs.mober.fleet.FleetException;
import pt.ua.tqs.mober.fleet.Hub;
import pt.ua.tqs.mober.user.Role;
import pt.ua.tqs.mober.user.User;
import pt.ua.tqs.mober.user.UserRepository;

/**
 * Supervisão de tickets pelo administrador (US-ADM-02), assunção (US-OP-01) e fecho (US-OP-02) pelo operador.
 */
@Service
class TicketService {

	@Schema(name = "TicketAssignee", description = "Operador responsável pelo ticket")
	record Assignee(
			@Schema(description = "Identificador do operador") Long id,
			@Schema(description = "Nome do operador") String name) {
	}

	@Schema(name = "TicketReporter", description = "Estafeta que reportou a avaria")
	record Reporter(
			@Schema(description = "Identificador do estafeta") Long id,
			@Schema(description = "Nome do estafeta") String name) {
	}

	/**
	 * O hub é o atual da bicicleta: fica vazio se ela estiver fora de um hub. Quem reportou e a localização só existem
	 * nos tickets que nasceram de um reporte.
	 */
	@Schema(description = "Ticket de manutenção")
	record TicketView(
			@Schema(description = "Identificador do ticket") Long id,
			@Schema(description = "Bicicleta do ticket") String fleetId,
			@Schema(description = "Estado atual da bicicleta") BicycleStatus bicycleStatus,
			@Schema(description = "Hub atual da bicicleta; vazio se estiver fora de um hub") String hubName,
			@Schema(description = "Tipo de ticket") TicketType type,
			@Schema(description = "Estado do ticket") TicketStatus status,
			@Schema(description = "Como o ticket foi criado") TicketOrigin origin,
			@Schema(description = "Descrição do problema") String description,
			@Schema(description = "Quando foi aberto") Instant createdAt,
			@Schema(description = "Prazo do SLA") Instant dueAt,
			@Schema(description = "Quando foi fechado; vazio se estiver aberto") Instant closedAt,
			@Schema(description = "Situação face ao prazo") SlaState sla,
			@Schema(description = "Operador responsável; vazio se não tiver") Assignee assignee,
			@Schema(description = "Quem reportou; só nos tickets vindos de um reporte") Reporter reporter,
			@Schema(description = "Latitude reportada; só nos tickets vindos de um reporte") BigDecimal latitude,
			@Schema(description = "Longitude reportada; só nos tickets vindos de um reporte") BigDecimal longitude,
			@Schema(description = "Notas do fecho") String resolutionNotes,
			@Schema(description = "Versão da descrição, para recusar um fecho com dados desatualizados") int descriptionVersion) {
	}

	/** Tipos de ticket que impedem a bicicleta enquanto estão por concluir (BR-MAN-04, BR-MAN-15). */
	private static final Set<TicketType> BLOCKING_TYPES = EnumSet.of(TicketType.AVARIA, TicketType.ACIDENTE);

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

	/**
	 * O operador responsável regista a reparação e fecha o ticket (BR-MAN-12, BR-MAN-13). Sem outra avaria por
	 * resolver, a bicicleta volta ao serviço (BR-MAN-14 a BR-MAN-16). Bloqueia a bicicleta, depois o ticket e, se for
	 * preciso, o hub (BR-MAN-17); se alguma regra falhar, nada muda.
	 */
	@Transactional
	TicketView close(Long ticketId, Long operatorId, String notes, String hubIdentifier) {
		return close(ticketId, operatorId, notes, hubIdentifier, 0);
	}

	@Transactional
	TicketView close(Long ticketId, Long operatorId, String notes, String hubIdentifier, int descriptionVersion) {
		String fleetId = tickets.findBicycleFleetId(ticketId)
				.orElseThrow(() -> new TicketException.NotFound("Ticket não encontrado"));
		Bicycle bicycle = bicycles.lock(fleetId).orElseThrow();
		Ticket ticket = tickets.findByIdForUpdate(ticketId).orElseThrow();
		if (ticket.getStatus() == TicketStatus.ABERTO) {
			throw new TicketException.Conflict("O ticket ainda não foi assumido");
		}
		if (ticket.isClosed()) {
			throw new TicketException.Conflict("O ticket já está concluído");
		}
		if (!ticket.getAssignee().getId().equals(operatorId)) {
			throw new TicketException.Conflict("Só o operador responsável pode fechar o ticket");
		}
		User operator = users.findById(operatorId)
				.orElseThrow(() -> new TicketException.NotFound("Operador não encontrado"));
		if (operator.isSuspended()) {
			throw new TicketException.Conflict("Só operadores com a conta ativa fecham tickets");
		}
		Instant now = clock.instant();
		if (ticket.descriptionVersion() != descriptionVersion) {
			throw new TicketException.Conflict("A descrição mudou. Revê as avarias antes de fechar o ticket.");
		}
		ticket.resolve(notes.strip(), now);
		if (!tickets.existsByBicycleAndIdNotAndTypeInAndStatusNot(bicycle, ticketId, BLOCKING_TYPES,
				TicketStatus.CONCLUIDO)) {
			try {
				bicycles.returnToService(bicycle, hubIdentifier);
			} catch (FleetException e) {
				throw translate(e);
			}
		}
		return view(ticket, now);
	}

	/** Um erro da frota (hub inexistente, inativo ou cheio) com o mesmo significado nas respostas dos tickets. */
	private static TicketException translate(FleetException exception) {
		return switch (exception) {
			case FleetException.NotFound e -> new TicketException.NotFound(e.getMessage());
			case FleetException.InvalidRequest e -> new TicketException.InvalidRequest(e.getMessage());
			default -> new TicketException.Conflict(exception.getMessage());
		};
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
				report == null ? null : report.getLatitude(), report == null ? null : report.getLongitude(),
				ticket.getResolutionNotes(), ticket.descriptionVersion());
	}
}
