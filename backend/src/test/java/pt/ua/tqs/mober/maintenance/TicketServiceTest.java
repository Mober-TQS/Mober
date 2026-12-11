package pt.ua.tqs.mober.maintenance;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import pt.ua.tqs.mober.fleet.Bicycle;
import pt.ua.tqs.mober.fleet.BicycleMaintenance;
import pt.ua.tqs.mober.fleet.BicycleStatus;
import pt.ua.tqs.mober.fleet.FleetException;
import pt.ua.tqs.mober.fleet.FleetTestData;
import pt.ua.tqs.mober.fleet.Hub;
import pt.ua.tqs.mober.maintenance.TicketService.TicketView;
import pt.ua.tqs.mober.user.Role;
import pt.ua.tqs.mober.user.User;
import pt.ua.tqs.mober.user.UserRepository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.params.provider.Arguments.arguments;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Regras BR-MAN-01 a BR-MAN-06 e o fecho (BR-MAN-12 a BR-MAN-15), sem base de dados. */
@ExtendWith(MockitoExtension.class)
class TicketServiceTest {

	private static final Instant NOW = Instant.parse("2026-12-07T10:00:00Z");
	private static final Duration SLA = Duration.ofHours(24);
	private static final String BIKE = "mober-bike-0001";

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

	@BeforeEach
	void setUp() {
		service = new TicketService(tickets, bicycles, users, new TicketProperties(SLA, Duration.ofHours(4)),
				Clock.fixed(NOW, ZoneOffset.UTC));
		lenient().when(bicycle.getFleetId()).thenReturn(BIKE);
		lenient().when(bicycle.getStatus()).thenReturn(BicycleStatus.DISPONIVEL);
		lenient().when(bicycles.lock(BIKE)).thenReturn(Optional.of(bicycle));
		lenient().when(tickets.save(any())).thenAnswer(call -> call.getArgument(0));
		lenient().when(users.findById(7L)).thenReturn(Optional.of(operator));
		lenient().when(operator.getId()).thenReturn(7L);
		lenient().when(operator.getRole()).thenReturn(Role.OPERATOR);
		lenient().when(operator.getName()).thenReturn("Carlos");
	}

	// ---- criar (BR-MAN-01 a BR-MAN-04) ----

	@Test
	void createsAnOpenManualTicketDueInTwentyFourHours() {
		when(bicycle.getCurrentHub()).thenReturn(new Hub("hub-forum", "Fórum", null, null, 3));

		TicketView created = service.create(BIKE, TicketType.AVARIA, "  Travões gastos ");

		assertThat(created.status()).isEqualTo(TicketStatus.ABERTO);
		assertThat(created.origin()).isEqualTo(TicketOrigin.MANUAL);
		assertThat(created.description()).isEqualTo("Travões gastos");
		assertThat(created.dueAt()).isEqualTo(NOW.plus(SLA));
		assertThat(created.sla()).isEqualTo(SlaState.DENTRO_DO_PRAZO);
		assertThat(created.assignee()).isNull();
		assertThat(created.hubName()).isEqualTo("Fórum");
	}

	@ParameterizedTest
	@EnumSource(names = { "AVARIA", "ACIDENTE" })
	void aFaultOrAnAccidentBlocksTheBicycle(TicketType type) {
		service.create(BIKE, type, "Problema");

		verify(bicycles).blockForFault(bicycle);
	}

	@Test
	void aPreventiveRevisionDoesNotBlockTheBicycle() {
		service.create(BIKE, TicketType.REVISAO_PREVENTIVA, "1000 km");

		verify(bicycles, never()).blockForFault(any());
	}

	@Test
	void aCollectionTicketCannotBeCreatedByHand() {
		assertThatThrownBy(() -> service.create(BIKE, TicketType.RECOLHA_NAO_DEVOLVIDA, "Recolher"))
				.isInstanceOf(TicketException.InvalidRequest.class);
		verifyNoInteractions(tickets, bicycles);
	}

	@Test
	void theBicycleHasToExist() {
		when(bicycles.lock("outra")).thenReturn(Optional.empty());

		assertThatThrownBy(() -> service.create("outra", TicketType.AVARIA, "Travões"))
				.isInstanceOf(TicketException.NotFound.class);
	}

	@ParameterizedTest
	@EnumSource(names = { "DISPONIVEL", "MANUTENCAO" })
	void anIdleBicycleGetsATicket(BicycleStatus status) {
		when(bicycle.getStatus()).thenReturn(status);

		assertThat(service.create(BIKE, TicketType.AVARIA, "Travões").bicycleStatus()).isEqualTo(status);
	}

	@ParameterizedTest
	@EnumSource(mode = EnumSource.Mode.EXCLUDE, names = { "DISPONIVEL", "MANUTENCAO" })
	void anyOtherBicycleDoesNotGetATicket(BicycleStatus status) {
		when(bicycle.getStatus()).thenReturn(status);

		assertThatThrownBy(() -> service.create(BIKE, TicketType.AVARIA, "Travões"))
				.isInstanceOf(TicketException.Conflict.class).hasMessageContaining(status.name());
		verify(tickets, never()).save(any());
		verify(bicycles, never()).blockForFault(any());
	}

	@Test
	void aSecondUnfinishedTicketOfTheSameTypeIsRejected() {
		when(tickets.existsByBicycleAndTypeAndStatusNot(bicycle, TicketType.AVARIA, TicketStatus.CONCLUIDO))
				.thenReturn(true);

		assertThatThrownBy(() -> service.create(BIKE, TicketType.AVARIA, "Travões"))
				.isInstanceOf(TicketException.Conflict.class);
		verify(tickets, never()).save(any());
	}

	// ---- atribuir (BR-MAN-06) ----

	@Test
	void assigningStartsTheTicketAndItCanBeReassigned() {
		Ticket ticket = existing(1, NOW);
		User other = new User("Dina", "dina@mober.test", "hash", Role.OPERATOR);
		when(users.findById(8L)).thenReturn(Optional.of(other));

		TicketView assigned = service.assign(1L, 7L);
		assertThat(assigned.status()).isEqualTo(TicketStatus.EM_CURSO);
		assertThat(assigned.assignee().name()).isEqualTo("Carlos");

		assertThat(service.assign(1L, 8L).assignee().name()).isEqualTo("Dina");
		assertThat(ticket.getAssignee()).isSameAs(other);
	}

	@ParameterizedTest
	@EnumSource(names = { "COURIER", "ADMIN" })
	void onlyOperatorsCanBeAssigned(Role role) {
		Ticket ticket = existing(1, NOW);
		when(operator.getRole()).thenReturn(role);

		assertThatThrownBy(() -> service.assign(1L, 7L)).isInstanceOf(TicketException.Conflict.class);
		assertThat(ticket.getStatus()).isEqualTo(TicketStatus.ABERTO);
	}

	@Test
	void aSuspendedOperatorCannotBeAssigned() {
		existing(1, NOW);
		when(operator.isSuspended()).thenReturn(true);

		assertThatThrownBy(() -> service.assign(1L, 7L)).isInstanceOf(TicketException.Conflict.class);
	}

	@Test
	void aClosedTicketCannotBeAssigned() {
		existing(1, NOW).close(NOW);

		assertThatThrownBy(() -> service.assign(1L, 7L)).isInstanceOf(TicketException.Conflict.class);
	}

	@Test
	void theTicketAndTheOperatorHaveToExist() {
		existing(1, NOW);

		assertThatThrownBy(() -> service.assign(99L, 7L)).isInstanceOf(TicketException.NotFound.class)
				.hasMessageContaining("Ticket");
		assertThatThrownBy(() -> service.assign(1L, 99L)).isInstanceOf(TicketException.NotFound.class)
				.hasMessageContaining("Operador");
	}

	// ---- assumir (US-OP-01) ----

	@Test
	void anActiveOperatorClaimsAnOpenTicket() {
		existing(1, NOW);

		TicketView claimed = service.claim(1L, 7L);

		assertThat(claimed.status()).isEqualTo(TicketStatus.EM_CURSO);
		assertThat(claimed.assignee().id()).isEqualTo(7L);
	}

	@Test
	void claimingAnAlreadyClaimedOrClosedTicketFailsWithConflict() {
		Ticket claimed = existing(1, NOW);
		claimed.assignTo(operator);
		assertThatThrownBy(() -> service.claim(1L, 7L)).isInstanceOf(TicketException.Conflict.class);

		Ticket closed = existing(2, NOW);
		closed.close(NOW);
		assertThatThrownBy(() -> service.claim(2L, 7L)).isInstanceOf(TicketException.Conflict.class);
	}

	// ---- listar ----

	@Test
	void listsUnfinishedTicketsFirstByDeadlineAndFiltersThem() {
		Ticket closed = ticket(1, NOW.minus(Duration.ofDays(3)));
		closed.close(NOW.minus(Duration.ofDays(3)));
		Ticket fresh = ticket(2, NOW);
		Ticket late = ticket(3, NOW.minus(Duration.ofHours(25)));
		Ticket atRisk = ticket(4, NOW.minus(Duration.ofHours(21)));
		when(tickets.findAllWithDetails()).thenReturn(List.of(closed, fresh, late, atRisk));

		assertThat(service.list(null, null)).extracting(TicketView::id).containsExactly(3L, 4L, 2L, 1L);
		assertThat(service.list(TicketStatus.CONCLUIDO, null)).extracting(TicketView::id).containsExactly(1L);
		assertThat(service.list(null, SlaState.EM_RISCO)).extracting(TicketView::id).containsExactly(4L);
		assertThat(service.list(TicketStatus.CONCLUIDO, SlaState.EM_RISCO)).isEmpty();
	}

	// ---- fechar (US-OP-02) ----

	@Test
	void theAssigneeClosesTheTicketAndTheBicycleReturnsToService() {
		inProgress(1);

		TicketView closed = service.close(1L, 7L, "  Travões afinados ", "hub-forum");

		assertThat(closed.status()).isEqualTo(TicketStatus.CONCLUIDO);
		assertThat(closed.resolutionNotes()).isEqualTo("Travões afinados");
		assertThat(closed.closedAt()).isEqualTo(NOW);
		verify(bicycles).returnToService(bicycle, "hub-forum");
	}

	@Test
	void anotherOpenFaultOrAccidentKeepsTheBicycleOutOfService() {
		inProgress(1);
		when(tickets.existsByBicycleAndIdNotAndTypeInAndStatusNot(bicycle, 1L,
				Set.of(TicketType.AVARIA, TicketType.ACIDENTE), TicketStatus.CONCLUIDO)).thenReturn(true);

		TicketView closed = service.close(1L, 7L, "Travões afinados", null);

		assertThat(closed.status()).isEqualTo(TicketStatus.CONCLUIDO);
		verify(bicycles, never()).returnToService(any(), any());
	}

	@Test
	void aTicketThatDoesNotExistCannotBeClosed() {
		assertThatThrownBy(() -> service.close(99L, 7L, "Reparada", null))
				.isInstanceOf(TicketException.NotFound.class);
		verifyNoInteractions(bicycles);
	}

	@Test
	void anUnclaimedTicketCannotBeClosed() {
		Ticket ticket = existing(1, NOW);
		when(tickets.findBicycleFleetId(1L)).thenReturn(Optional.of(BIKE));

		assertCloseIsRefused(7L, "ainda não foi assumido");
		assertThat(ticket.getStatus()).isEqualTo(TicketStatus.ABERTO);
	}

	@Test
	void aClosedTicketCannotBeClosedAgain() {
		inProgress(1).close(NOW);

		assertCloseIsRefused(7L, "já está concluído");
	}

	@Test
	void onlyTheAssigneeClosesTheTicket() {
		Ticket ticket = inProgress(1);

		assertCloseIsRefused(8L, "operador responsável");
		assertThat(ticket.getStatus()).isEqualTo(TicketStatus.EM_CURSO);
	}

	@Test
	void aSuspendedOperatorCannotCloseTheTicket() {
		Ticket ticket = inProgress(1);
		when(operator.isSuspended()).thenReturn(true);

		assertCloseIsRefused(7L, "conta ativa");
		assertThat(ticket.getStatus()).isEqualTo(TicketStatus.EM_CURSO);
	}

	static Stream<Arguments> fleetErrors() {
		return Stream.of(arguments(FleetTestData.unknownHub(), TicketException.NotFound.class),
				arguments(FleetTestData.missingHub(), TicketException.InvalidRequest.class),
				arguments(FleetTestData.inactiveHub(), TicketException.Conflict.class),
				arguments(FleetTestData.fullHub(), TicketException.Conflict.class));
	}

	@ParameterizedTest
	@MethodSource("fleetErrors")
	void aHubProblemKeepsItsMeaningInTheTicketError(FleetException fleetError, Class<? extends TicketException> expected) {
		inProgress(1);
		doThrow(fleetError).when(bicycles).returnToService(bicycle, "hub-forum");

		assertThatThrownBy(() -> service.close(1L, 7L, "Reparada", "hub-forum"))
				.isInstanceOf(expected).hasMessage(fleetError.getMessage());
	}

	private void assertCloseIsRefused(Long operatorId, String reason) {
		assertThatThrownBy(() -> service.close(1L, operatorId, "Reparada", null))
				.isInstanceOf(TicketException.Conflict.class).hasMessageContaining(reason);
		verify(bicycles, never()).returnToService(any(), any());
	}

	/** Um ticket em curso, atribuído ao operador 7, cuja bicicleta o fecho consegue encontrar. */
	private Ticket inProgress(long id) {
		Ticket ticket = existing(id, NOW);
		ticket.assignTo(operator);
		when(tickets.findBicycleFleetId(id)).thenReturn(Optional.of(BIKE));
		return ticket;
	}

	private Ticket ticket(long id, Instant createdAt) {
		Ticket ticket = new Ticket(bicycle, TicketType.AVARIA, TicketOrigin.MANUAL, "Travões", createdAt, SLA);
		ReflectionTestUtils.setField(ticket, "id", id);
		return ticket;
	}

	private Ticket existing(long id, Instant createdAt) {
		Ticket ticket = ticket(id, createdAt);
		lenient().when(tickets.findByIdForUpdate(id)).thenReturn(Optional.of(ticket));
		return ticket;
	}
}
