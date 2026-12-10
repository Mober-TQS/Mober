package pt.ua.tqs.mober.maintenance;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import pt.ua.tqs.mober.fleet.Bicycle;
import pt.ua.tqs.mober.fleet.BicycleMaintenance;
import pt.ua.tqs.mober.fleet.Hub;
import pt.ua.tqs.mober.user.Role;
import pt.ua.tqs.mober.user.User;
import pt.ua.tqs.mober.user.UserRepository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** O ticket que nasce de um reporte de avaria (BR-EST08-06 e BR-EST08-07). */
@ExtendWith(MockitoExtension.class)
class FaultReportServiceTest {

	private static final Instant NOW = Instant.parse("2026-12-10T10:00:00Z");
	private static final Long COURIER_ID = 1L;

	@Mock
	TicketRepository tickets;

	@Mock
	BicycleMaintenance bicycles;

	@Mock
	UserRepository users;

	private FaultReportService service;
	private final User courier = new User("André", "andre@mober.test", "hash", Role.COURIER);
	private final Bicycle bicycle = new Bicycle("bike-1",
			new Hub("hub-forum", "Fórum", new BigDecimal("40.6"), new BigDecimal("-8.6"), 3));

	@BeforeEach
	void setUp() {
		service = new FaultReportService(tickets, bicycles, users,
				new TicketProperties(Duration.ofHours(24), Duration.ofHours(4)), Clock.fixed(NOW, ZoneOffset.UTC));
	}

	@Test
	void aReportOpensAFaultTicketWithTheReporterTheLocationAndADayToSolveIt() {
		theCourierIsRiding();

		FaultReportService.FaultReportView view = service.report(COURIER_ID, "  Travão não trava  ",
				new BigDecimal("40.6412"), new BigDecimal("-8.6501"));

		Ticket ticket = savedTicket();
		assertThat(ticket.getBicycle()).isSameAs(bicycle);
		assertThat(ticket.getType()).isEqualTo(TicketType.AVARIA);
		assertThat(ticket.getOrigin()).isEqualTo(TicketOrigin.REPORTE);
		assertThat(ticket.getStatus()).isEqualTo(TicketStatus.ABERTO);
		assertThat(ticket.getAssignee()).isNull();
		assertThat(ticket.getReporter()).isSameAs(courier);
		assertThat(ticket.getDescription()).isEqualTo("Travão não trava");
		assertThat(ticket.getLatitude()).isEqualByComparingTo("40.6412");
		assertThat(ticket.getLongitude()).isEqualByComparingTo("-8.6501");
		assertThat(ticket.getCreatedAt()).isEqualTo(NOW);
		assertThat(ticket.getDueAt()).isEqualTo(NOW.plus(Duration.ofHours(24)));
		assertThat(view.fleetId()).isEqualTo("bike-1");
		assertThat(view.status()).isEqualTo(TicketStatus.ABERTO);
		assertThat(view.dueAt()).isEqualTo(ticket.getDueAt());
	}

	@Test
	void theLocationIsOptional() {
		theCourierIsRiding();

		service.report(COURIER_ID, "Pneu furado", null, null);

		assertThat(savedTicket().getLatitude()).isNull();
		assertThat(savedTicket().getLongitude()).isNull();
	}

	@Test
	void withoutAnOpenRideThereIsNothingToReport() {
		when(bicycles.endRideForFault(COURIER_ID, NOW)).thenReturn(Optional.empty());

		assertThatThrownBy(() -> service.report(COURIER_ID, "Pneu furado", null, null))
				.isInstanceOf(TicketException.Conflict.class)
				.hasMessageContaining("viagem em curso");

		verifyNoInteractions(tickets);
	}

	private void theCourierIsRiding() {
		when(bicycles.endRideForFault(COURIER_ID, NOW)).thenReturn(Optional.of(bicycle));
		when(users.getReferenceById(COURIER_ID)).thenReturn(courier);
		when(tickets.save(any())).thenAnswer(call -> call.getArgument(0));
	}

	private Ticket savedTicket() {
		ArgumentCaptor<Ticket> saved = ArgumentCaptor.forClass(Ticket.class);
		verify(tickets, atLeastOnce()).save(saved.capture());
		return saved.getValue();
	}
}
