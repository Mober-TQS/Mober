package pt.ua.tqs.mober.maintenance;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

import pt.ua.tqs.mober.fleet.Bicycle;
import pt.ua.tqs.mober.fleet.BicycleRepository;
import pt.ua.tqs.mober.fleet.BicycleStatus;
import pt.ua.tqs.mober.fleet.FleetTestData;
import pt.ua.tqs.mober.fleet.Hub;
import pt.ua.tqs.mober.fleet.HubRepository;
import pt.ua.tqs.mober.fleet.PickupMqttTestConfig;
import pt.ua.tqs.mober.fleet.VehicleFault;
import pt.ua.tqs.mober.user.Role;
import pt.ua.tqs.mober.user.User;
import pt.ua.tqs.mober.user.UserRepository;

import static org.assertj.core.api.Assertions.assertThat;

/** O que uma avaria comunicada pela bicicleta faz ao ticket, à viagem, à reserva e ao dinheiro (SCRUM-300). */
@SpringBootTest(properties = {
		"spring.datasource.url=jdbc:h2:mem:telemetryfault;DB_CLOSE_DELAY=-1",
		"spring.datasource.driver-class-name=org.h2.Driver",
		"spring.jpa.hibernate.ddl-auto=create-drop",
		// Para a tarefa automática não expirar a reserva antes do teste
		"mober.reservations.expiration-interval-ms=3600000" })
@Import(PickupMqttTestConfig.class)
class TelemetryFaultServiceTest {

	private static final String BIKE = "bike-1";
	private static final String WARNING = "BRAKE_WEAR";
	private static final String CRITICAL = "BATTERY_OVERHEAT";

	@Autowired TelemetryFaultService faults;
	@Autowired TicketService ticketService;
	@Autowired TicketRepository tickets;
	@Autowired BicycleRepository bicycles;
	@Autowired HubRepository hubs;
	@Autowired UserRepository users;
	@Autowired JdbcTemplate jdbc;
	@Autowired ApplicationContext context;

	private Long courierId;
	private Long operatorId;
	private Instant clock;

	@BeforeEach
	void aBicycleInAHub() {
		for (String table : List.of("maintenance_ticket", "fault_report", "pickup_command", "pickup_attempt", "payment",
				"telemetry_receipt", "usage_period", "usage", "reservation", "deposit_authorization", "bicycle", "hub")) {
			jdbc.update("delete from " + table);
		}
		users.deleteAll();
		courierId = users.save(new User("André", "andre@mober.test", "hash", Role.COURIER)).getId();
		operatorId = users.save(new User("Carlos", "carlos@mober.test", "hash", Role.OPERATOR)).getId();
		Hub hub = hubs.save(new Hub("hub-forum", "Fórum", new BigDecimal("40.6"), new BigDecimal("-8.6"), 3));
		bicycles.save(new Bicycle(BIKE, hub));
		clock = Instant.now().minusSeconds(60);
	}

	/** Cada notícia é mais recente do que a anterior, como nas leituras do simulador. */
	private void theBicycleReports(String code) {
		clock = clock.plusSeconds(1);
		faults.handle(new VehicleFault(BIKE, code, CRITICAL.equals(code), clock));
	}

	private Bicycle bicycle() {
		return bicycles.findByFleetId(BIKE).orElseThrow();
	}

	// ---- bicicleta parada ----

	@Test
	void aFaultOnAnAvailableBicycleBlocksItAndOpensATicket() {
		theBicycleReports(WARNING);

		assertThat(bicycle().getStatus()).isEqualTo(BicycleStatus.DISPONIVEL);
		assertThat(bicycle().isFaultBlocked()).isTrue();
		assertThat(tickets.findAll()).singleElement().satisfies(ticket -> {
			assertThat(ticket.getType()).isEqualTo(TicketType.AVARIA);
			assertThat(ticket.getOrigin()).isEqualTo(TicketOrigin.TELEMETRIA);
			assertThat(ticket.getStatus()).isEqualTo(TicketStatus.ABERTO);
			assertThat(ticket.getDescription()).contains(WARNING);
			assertThat(ticket.getUsagePeriod()).isNull();
		});
	}

	/** A telemetria repete a avaria de 10 em 10 segundos, e o evento também a dá. */
	@Test
	void theSameFaultIsHandledOnlyOnce() {
		theBicycleReports(WARNING);
		theBicycleReports(WARNING);

		assertThat(tickets.count()).isEqualTo(1);
	}

	@Test
	void aFaultThatGoesAwayByItselfKeepsTheTicketForTheOperator() {
		theBicycleReports(WARNING);
		theBicycleReports(null);

		assertThat(bicycle().isFaultBlocked()).isTrue();
		assertThat(tickets.findAll()).singleElement()
				.satisfies(ticket -> assertThat(ticket.getStatus()).isEqualTo(TicketStatus.ABERTO));
	}

	@Test
	void theFaultThatComesBackWhileTheTicketIsOpenDoesNotOpenAnother() {
		theBicycleReports(WARNING);
		theBicycleReports(null);
		theBicycleReports(WARNING);

		assertThat(tickets.count()).isEqualTo(1);
	}

	@Test
	void theFaultThatComesBackAfterTheRepairOpensANewTicket() {
		theBicycleReports(WARNING);
		theOperatorClosesTheTicket();
		assertThat(bicycle().isFaultBlocked()).isFalse();

		// O simulador ainda não cumpriu a ordem de reparação: continua a ser a avaria já resolvida
		theBicycleReports(WARNING);
		assertThat(tickets.count()).isEqualTo(1);

		theBicycleReports(null);
		theBicycleReports(WARNING);
		assertThat(tickets.count()).isEqualTo(2);
		assertThat(bicycle().isFaultBlocked()).isTrue();
	}

	@Test
	void oldNewsAreIgnored() {
		theBicycleReports(WARNING);
		theBicycleReports(null);
		theOperatorClosesTheTicket();

		faults.handle(new VehicleFault(BIKE, WARNING, false, clock.minusSeconds(30)));

		assertThat(tickets.count()).isEqualTo(1);
		assertThat(bicycle().isFaultBlocked()).isFalse();
	}

	/** Um relógio adiantado não pode fazer ignorar tudo o que a bicicleta disser a seguir. */
	@Test
	void aDateInTheFutureDoesNotSilenceTheBicycle() {
		faults.handle(new VehicleFault(BIKE, WARNING, false, Instant.now().plusSeconds(86_400)));
		faults.handle(new VehicleFault(BIKE, null, false, Instant.now().plusSeconds(86_400)));
		theOperatorClosesTheTicket();

		faults.handle(new VehicleFault(BIKE, CRITICAL, true, Instant.now().plusSeconds(86_400)));

		assertThat(tickets.count()).isEqualTo(2);
	}

	/** Sem ticket ninguém saberia da avaria, e ela seria dada como reparada no regresso ao serviço (BR-TEL-08). */
	@ParameterizedTest
	@EnumSource(names = { "SUSPEITA_AVARIA", "MANUTENCAO" })
	void aFaultOutOfServiceAlsoNeedsATicketBeforeTheBicycleReturns(BicycleStatus status) {
		FleetTestData.putInStateOfAnotherFlow(bicycles, BIKE, status);

		theBicycleReports(CRITICAL);

		assertThat(bicycle().getStatus()).isEqualTo(status);
		assertThat(bicycle().isFaultBlocked()).isTrue();
		assertThat(tickets.findAll()).singleElement()
				.satisfies(ticket -> assertThat(ticket.getDescription()).contains(CRITICAL));

		theOperatorClosesTheTicket();
		assertThat(bicycle().getStatus()).isEqualTo(BicycleStatus.DISPONIVEL);
		assertThat(bicycle().isFaultBlocked()).isFalse();
	}

	@Test
	void aRetiredBicycleNeverReturnsSoItDoesNotGetATicket() {
		FleetTestData.putInStateOfAnotherFlow(bicycles, BIKE, BicycleStatus.RETIRADA);

		theBicycleReports(CRITICAL);

		assertThat(tickets.count()).isZero();
	}

	@Test
	void aFaultAfterTheCourierReportIsAddedToTheSameTicket() {
		FleetTestData.startRide(context, courierId, BIKE);
		context.getBean(FaultReportService.class).report(courierId, "Pneu furado", null, null);

		theBicycleReports(CRITICAL);
		theBicycleReports(null);
		theBicycleReports(CRITICAL);

		assertThat(tickets.findAll()).singleElement().satisfies(ticket -> assertThat(ticket.getDescription())
				.startsWith("Pneu furado").containsOnlyOnce(CRITICAL));
	}

	/** Uma descrição cheia não pode esconder a avaria nem fazer falhar a gravação. */
	@Test
	void aFaultThatDoesNotFitInTheOpenTicketGetsItsOwn() {
		ticketService.create(BIKE, TicketType.AVARIA, "x".repeat(Ticket.MAX_DESCRIPTION));

		theBicycleReports(CRITICAL);

		assertThat(tickets.findAll()).hasSize(2)
				.anySatisfy(ticket -> assertThat(ticket.getDescription()).contains(CRITICAL));
	}

	@Test
	void anUnknownBicycleIsIgnored() {
		faults.handle(new VehicleFault("outra", WARNING, false, Instant.now()));

		assertThat(tickets.count()).isZero();
	}

	// ---- bicicleta reservada ----

	@ParameterizedTest
	@ValueSource(strings = { WARNING, CRITICAL })
	void aFaultCancelsTheReservationAndGivesTheMoneyBack(String code) {
		FleetTestData.charge(context, BIKE);
		FleetTestData.reserve(context, courierId, BIKE);

		theBicycleReports(code);

		assertThat(text("select status from reservation")).isEqualTo("CANCELADA");
		assertThat(text("select status from deposit_authorization")).isEqualTo("RELEASED");
		assertThat(refunds()).containsExactly(new BigDecimal("5.00"));
		assertThat(bicycle().getStatus()).isEqualTo(BicycleStatus.DISPONIVEL);
		assertThat(bicycle().isFaultBlocked()).isTrue();
		assertThat(tickets.count()).isEqualTo(1);
		// O estafeta fica livre para reservar outra
		bicycles.save(new Bicycle("bike-2", hubs.findByIdentifier("hub-forum").orElseThrow()));
		FleetTestData.charge(context, "bike-2");
		FleetTestData.reserve(context, courierId, "bike-2");
	}

	/** A reserva já tinha acabado sem levantamento: a taxa não se devolve, como em qualquer expiração. */
	@Test
	void aFaultOnAnOverdueReservationOnlyExpiresIt() {
		FleetTestData.charge(context, BIKE);
		FleetTestData.reserve(context, courierId, BIKE);
		jdbc.update("update reservation set expires_at = ?", Timestamp.from(Instant.now().minusSeconds(5)));

		theBicycleReports(CRITICAL);

		assertThat(text("select status from reservation")).isEqualTo("EXPIRADA");
		assertThat(text("select status from deposit_authorization")).isEqualTo("RELEASED");
		assertThat(refunds()).isEmpty();
		assertThat(bicycle().getStatus()).isEqualTo(BicycleStatus.DISPONIVEL);
		assertThat(bicycle().isFaultBlocked()).isTrue();
	}

	// ---- bicicleta em viagem ----

	@Test
	void aCriticalFaultEndsTheRideForFree() {
		FleetTestData.startRide(context, courierId, BIKE);

		theBicycleReports(CRITICAL);

		assertTheRideEndedForFree();
		assertThat(tickets.findAll()).singleElement()
				.satisfies(ticket -> assertThat(ticket.getUsagePeriod()).isNotNull());
	}

	@Test
	void aCriticalFaultEndsTheRideEvenIfThereIsAlreadyATicket() {
		FleetTestData.startRide(context, courierId, BIKE);
		theBicycleReports(WARNING);

		theBicycleReports(CRITICAL);

		assertTheRideEndedForFree();
		assertThat(tickets.findAll()).singleElement()
				.satisfies(ticket -> assertThat(ticket.getDescription()).contains(WARNING, CRITICAL));
	}

	@Test
	void aWarningLetsTheRideGoOnButBlocksTheNextOne() {
		FleetTestData.startRide(context, courierId, BIKE);

		theBicycleReports(WARNING);

		assertThat(bicycle().getStatus()).isEqualTo(BicycleStatus.EM_USO);
		assertThat(bicycle().isFaultBlocked()).isTrue();
		assertThat(text("select status from usage")).isEqualTo("ATIVA");
		assertThat(text("select status from deposit_authorization")).isEqualTo("AUTHORIZED");
		assertThat(refunds()).isEmpty();
		assertThat(tickets.findAll()).singleElement()
				.satisfies(ticket -> assertThat(ticket.getUsagePeriod()).isNotNull());
	}

	/** O reporte do estafeta tem o mesmo acerto que a avaria crítica. */
	@Test
	void theCourierReportAlsoEndsTheRideForFree() {
		FleetTestData.startRide(context, courierId, BIKE);

		context.getBean(FaultReportService.class).report(courierId, "Pneu furado", null, null);

		assertTheRideEndedForFree();
	}

	/** O desbloqueio pode estar a chegar à bicicleta: a avaria é tratada na leitura a seguir. */
	@Test
	void duringAPickupTheFaultWaitsForTheNextReading() {
		jdbc.update("update bicycle set pending_pickup_key = 'pedido-1'");
		theBicycleReports(WARNING);
		assertThat(tickets.count()).isZero();

		jdbc.update("update bicycle set pending_pickup_key = null");
		theBicycleReports(WARNING);
		assertThat(tickets.count()).isEqualTo(1);
	}

	private void assertTheRideEndedForFree() {
		assertThat(text("select status from usage")).isEqualTo("CONCLUIDA");
		assertThat(jdbc.queryForObject("select total_cost from usage", BigDecimal.class)).isEqualByComparingTo("0");
		assertThat(jdbc.queryForObject("select count(*) from usage_period where ended_at is null", Integer.class)).isZero();
		assertThat(text("select status from deposit_authorization")).isEqualTo("RELEASED");
		assertThat(refunds()).containsExactly(new BigDecimal("5.00"));
		assertThat(bicycle().getStatus()).isEqualTo(BicycleStatus.SUSPEITA_AVARIA);
		assertThat(bicycle().isFaultBlocked()).isTrue();
	}

	private void theOperatorClosesTheTicket() {
		Long ticketId = tickets.findAll().getFirst().getId();
		ticketService.claim(ticketId, operatorId);
		ticketService.close(ticketId, operatorId, "Reparada", "hub-forum");
	}

	private String text(String query) {
		return jdbc.queryForObject(query, String.class);
	}

	private List<BigDecimal> refunds() {
		return jdbc.queryForList("select amount from payment where type = 'RESERVATION_REFUND' and status = 'SUCCEEDED'",
				BigDecimal.class);
	}
}
