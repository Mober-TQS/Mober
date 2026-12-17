package pt.ua.tqs.mober.maintenance;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.EnumSet;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvFileSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import pt.ua.tqs.mober.fleet.Bicycle;
import pt.ua.tqs.mober.fleet.BicycleMaintenance;
import pt.ua.tqs.mober.fleet.FleetException;
import pt.ua.tqs.mober.fleet.FleetTestData;
import pt.ua.tqs.mober.maintenance.TicketService.TicketView;
import pt.ua.tqs.mober.user.User;
import pt.ua.tqs.mober.user.UserRepository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Combinatorial 2-wise (PICT) tests for {@link TicketService#close(Long, Long, String, String, int)}.
 */
@ExtendWith(MockitoExtension.class)
class TicketClosurePairwiseTest {

	private static final Instant NOW = Instant.parse("2026-12-07T10:00:00Z");
	private static final Duration SLA = Duration.ofHours(24);
	private static final String BIKE = "mober-bike-0001";
	private static final long TICKET_ID = 1L;
	private static final long ASSIGNEE_ID = 7L;
	private static final long OTHER_OPERATOR_ID = 8L;
	private static final Set<ExpectedOutcome> EXECUTED_OUTCOMES = EnumSet.noneOf(ExpectedOutcome.class);

	enum TicketExists {
		EXISTS, MISSING
	}

	enum AssigneeMatch {
		MATCHING, OTHER_OPERATOR
	}

	enum OperatorState {
		ACTIVE, SUSPENDED, NOT_FOUND
	}

	enum DescriptionVersion {
		MATCH, MISMATCH
	}

	enum HubOutcome {
		OK, UNKNOWN_HUB, MISSING_HUB, INACTIVE_HUB, FULL_HUB
	}

	enum ExpectedOutcome {
		SUCCESS_RETURNED_TO_SERVICE,
		SUCCESS_KEPT_OUT_OF_SERVICE,
		NOT_FOUND_TICKET,
		CONFLICT_NOT_CLAIMED,
		CONFLICT_ALREADY_CLOSED,
		CONFLICT_WRONG_OPERATOR,
		NOT_FOUND_OPERATOR,
		CONFLICT_SUSPENDED_OPERATOR,
		CONFLICT_DESCRIPTION_CHANGED,
		NOT_FOUND_HUB,
		INVALID_REQUEST_HUB,
		CONFLICT_HUB_INACTIVE,
		CONFLICT_HUB_FULL
	}

	@Mock
	TicketRepository tickets;

	@Mock
	BicycleMaintenance bicycles;

	@Mock
	UserRepository users;

	@Mock
	Bicycle bicycle;

	@Mock
	User operator;

	TicketService service;

	@BeforeAll
	static void resetExecutedOutcomes() {
		EXECUTED_OUTCOMES.clear();
	}

	@AfterAll
	static void verifyAllOutcomesCovered() {
		assertThat(EXECUTED_OUTCOMES).containsExactlyInAnyOrder(ExpectedOutcome.values());
	}

	@BeforeEach
	void setUp() {
		service = new TicketService(tickets, bicycles, users, new TicketProperties(SLA, Duration.ofHours(4)),
				Clock.fixed(NOW, ZoneOffset.UTC));
	}

	@ParameterizedTest(name = "[{index}] exists={0}, status={1}, assignee={2}, op={3}, desc={4}, blocking={5}, hub={6} -> {7}")
	@CsvFileSource(resources = "/pairwise/ticket_closure.csv", numLinesToSkip = 1)
	void closeEnforcesPreconditionsAndHubTranslationInExactOrder(TicketExists ticketExists, TicketStatus ticketStatus,
			AssigneeMatch assigneeMatch, OperatorState operatorState, DescriptionVersion descriptionVersion,
			boolean otherBlockingTicket, HubOutcome hubOutcome, ExpectedOutcome expectedOutcome) {

		EXECUTED_OUTCOMES.add(expectedOutcome);

		if (ticketExists == TicketExists.MISSING) {
			when(tickets.findBicycleFleetId(TICKET_ID)).thenReturn(Optional.empty());
		} else {
			Ticket ticket = new Ticket(bicycle, TicketType.AVARIA, TicketOrigin.MANUAL, "Travões", NOW, SLA);
			ReflectionTestUtils.setField(ticket, "id", TICKET_ID);
			if (ticketStatus == TicketStatus.EM_CURSO) {
				ticket.assignTo(operator);
			} else if (ticketStatus == TicketStatus.CONCLUIDO) {
				ticket.assignTo(operator);
				ticket.close(NOW);
			}
			when(tickets.findBicycleFleetId(TICKET_ID)).thenReturn(Optional.of(BIKE));
			when(bicycles.lock(BIKE)).thenReturn(Optional.of(bicycle));
			when(tickets.findByIdForUpdate(TICKET_ID)).thenReturn(Optional.of(ticket));
		}

		long callerOperatorId = assigneeMatch == AssigneeMatch.MATCHING ? ASSIGNEE_ID : OTHER_OPERATOR_ID;

		boolean reachesAssigneeCheck = ticketExists == TicketExists.EXISTS && ticketStatus == TicketStatus.EM_CURSO;
		if (reachesAssigneeCheck) {
			when(operator.getId()).thenReturn(ASSIGNEE_ID);
		}

		boolean reachesOperatorLookup = reachesAssigneeCheck && assigneeMatch == AssigneeMatch.MATCHING;
		if (reachesOperatorLookup) {
			switch (operatorState) {
				case ACTIVE -> {
					when(users.findById(callerOperatorId)).thenReturn(Optional.of(operator));
					when(operator.isSuspended()).thenReturn(false);
				}
				case SUSPENDED -> {
					when(users.findById(callerOperatorId)).thenReturn(Optional.of(operator));
					when(operator.isSuspended()).thenReturn(true);
				}
				case NOT_FOUND -> when(users.findById(callerOperatorId)).thenReturn(Optional.empty());
			}
		}

		int requestedVersion = descriptionVersion == DescriptionVersion.MATCH ? 0 : 1;

		boolean reachesBlockingCheck = reachesOperatorLookup && operatorState == OperatorState.ACTIVE
				&& descriptionVersion == DescriptionVersion.MATCH;
		if (reachesBlockingCheck) {
			when(tickets.existsByBicycleAndIdNotAndTypeInAndStatusNot(bicycle, TICKET_ID,
					Set.of(TicketType.AVARIA, TicketType.ACIDENTE), TicketStatus.CONCLUIDO))
					.thenReturn(otherBlockingTicket);
		}

		boolean reachesReturnToService = reachesBlockingCheck && !otherBlockingTicket;
		if (reachesReturnToService) {
			if (hubOutcome == HubOutcome.OK) {
				when(bicycle.getFleetId()).thenReturn(BIKE);
				when(operator.getName()).thenReturn("Carlos");
			} else {
				FleetException fleetError = switch (hubOutcome) {
					case OK -> throw new IllegalStateException();
					case UNKNOWN_HUB -> FleetTestData.unknownHub();
					case MISSING_HUB -> FleetTestData.missingHub();
					case INACTIVE_HUB -> FleetTestData.inactiveHub();
					case FULL_HUB -> FleetTestData.fullHub();
				};
				doThrow(fleetError).when(bicycles).returnToService(bicycle, "hub-forum");
			}
		} else if (reachesBlockingCheck) {
			// SUCCESS_KEPT_OUT_OF_SERVICE still builds TicketView without calling returnToService
			when(bicycle.getFleetId()).thenReturn(BIKE);
			when(operator.getName()).thenReturn("Carlos");
		}

		switch (expectedOutcome) {
			case SUCCESS_RETURNED_TO_SERVICE -> {
				TicketView closed = service.close(TICKET_ID, callerOperatorId, "  Travões afinados ", "hub-forum",
						requestedVersion);
				assertThat(closed.status()).isEqualTo(TicketStatus.CONCLUIDO);
				assertThat(closed.resolutionNotes()).isEqualTo("Travões afinados");
				assertThat(closed.closedAt()).isEqualTo(NOW);
				verify(bicycles).returnToService(bicycle, "hub-forum");
			}
			case SUCCESS_KEPT_OUT_OF_SERVICE -> {
				TicketView closed = service.close(TICKET_ID, callerOperatorId, "  Travões afinados ", "hub-forum",
						requestedVersion);
				assertThat(closed.status()).isEqualTo(TicketStatus.CONCLUIDO);
				assertThat(closed.resolutionNotes()).isEqualTo("Travões afinados");
				assertThat(closed.closedAt()).isEqualTo(NOW);
				verify(bicycles, never()).returnToService(any(), any());
			}
			case NOT_FOUND_TICKET -> {
				assertThatThrownBy(() -> service.close(TICKET_ID, callerOperatorId, "Reparada", "hub-forum",
						requestedVersion))
						.isInstanceOf(TicketException.NotFound.class)
						.hasMessageContaining("Ticket");
				verifyNoInteractions(bicycles);
			}
			case CONFLICT_NOT_CLAIMED -> {
				assertThatThrownBy(() -> service.close(TICKET_ID, callerOperatorId, "Reparada", "hub-forum",
						requestedVersion))
						.isInstanceOf(TicketException.Conflict.class)
						.hasMessageContaining("ainda não foi assumido");
				verify(bicycles, never()).returnToService(any(), any());
			}
			case CONFLICT_ALREADY_CLOSED -> {
				assertThatThrownBy(() -> service.close(TICKET_ID, callerOperatorId, "Reparada", "hub-forum",
						requestedVersion))
						.isInstanceOf(TicketException.Conflict.class)
						.hasMessageContaining("já está concluído");
				verify(bicycles, never()).returnToService(any(), any());
			}
			case CONFLICT_WRONG_OPERATOR -> {
				assertThatThrownBy(() -> service.close(TICKET_ID, callerOperatorId, "Reparada", "hub-forum",
						requestedVersion))
						.isInstanceOf(TicketException.Conflict.class)
						.hasMessageContaining("operador responsável");
				verify(bicycles, never()).returnToService(any(), any());
			}
			case NOT_FOUND_OPERATOR -> {
				assertThatThrownBy(() -> service.close(TICKET_ID, callerOperatorId, "Reparada", "hub-forum",
						requestedVersion))
						.isInstanceOf(TicketException.NotFound.class)
						.hasMessageContaining("Operador");
				verify(bicycles, never()).returnToService(any(), any());
			}
			case CONFLICT_SUSPENDED_OPERATOR -> {
				assertThatThrownBy(() -> service.close(TICKET_ID, callerOperatorId, "Reparada", "hub-forum",
						requestedVersion))
						.isInstanceOf(TicketException.Conflict.class)
						.hasMessageContaining("conta ativa");
				verify(bicycles, never()).returnToService(any(), any());
			}
			case CONFLICT_DESCRIPTION_CHANGED -> {
				assertThatThrownBy(() -> service.close(TICKET_ID, callerOperatorId, "Reparada", "hub-forum",
						requestedVersion))
						.isInstanceOf(TicketException.Conflict.class)
						.hasMessageContaining("descrição mudou");
				verify(bicycles, never()).returnToService(any(), any());
			}
			case NOT_FOUND_HUB -> assertThatThrownBy(() -> service.close(TICKET_ID, callerOperatorId, "Reparada",
					"hub-forum", requestedVersion))
					.isInstanceOf(TicketException.NotFound.class)
					.hasMessage("Hub não encontrado");
			case INVALID_REQUEST_HUB -> assertThatThrownBy(() -> service.close(TICKET_ID, callerOperatorId, "Reparada",
					"hub-forum", requestedVersion))
					.isInstanceOf(TicketException.InvalidRequest.class)
					.hasMessage("É obrigatório indicar o hub onde a bicicleta fica");
			case CONFLICT_HUB_INACTIVE -> assertThatThrownBy(() -> service.close(TICKET_ID, callerOperatorId, "Reparada",
					"hub-forum", requestedVersion))
					.isInstanceOf(TicketException.Conflict.class)
					.hasMessage("O hub está inativo");
			case CONFLICT_HUB_FULL -> assertThatThrownBy(() -> service.close(TICKET_ID, callerOperatorId, "Reparada",
					"hub-forum", requestedVersion))
					.isInstanceOf(TicketException.Conflict.class)
					.hasMessage("O hub não tem vagas livres");
		}
	}
}
