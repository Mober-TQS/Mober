package pt.ua.tqs.mober.maintenance;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;

import pt.ua.tqs.mober.TestDatabaseConfig;
import pt.ua.tqs.mober.fleet.Bicycle;
import pt.ua.tqs.mober.fleet.BicycleRepository;
import pt.ua.tqs.mober.fleet.BicycleStatus;
import pt.ua.tqs.mober.fleet.FleetTestData;
import pt.ua.tqs.mober.fleet.Hub;
import pt.ua.tqs.mober.fleet.HubRepository;
import pt.ua.tqs.mober.fleet.VehicleFault;
import pt.ua.tqs.mober.user.Role;
import pt.ua.tqs.mober.user.User;
import pt.ua.tqs.mober.user.UserRepository;

import static org.assertj.core.api.Assertions.assertThat;

/** Em PostgreSQL: a avaria crítica chega no mesmo instante em que o estafeta usa a bicicleta (SCRUM-300). */
@SpringBootTest
@Import({TestDatabaseConfig.class, pt.ua.tqs.mober.fleet.PickupMqttTestConfig.class})
class TelemetryFaultConcurrencyIT {

	private static final String BIKE = "bike-fault";

	@Autowired
	TelemetryFaultService faults;

	@Autowired
	TicketRepository tickets;

	@Autowired
	TicketService ticketService;

	@Autowired
	BicycleRepository bicycles;

	@Autowired
	HubRepository hubs;

	@Autowired
	UserRepository users;

	@Autowired
	JdbcTemplate jdbc;

	@Autowired
	ApplicationContext context;

	/** A base é partilhada com outros testes, que não sabem apagar tickets nem viagens. */
	@AfterEach
	void clean() {
		tickets.deleteAll();
		jdbc.update("delete from fault_occurrence");
		jdbc.update("delete from fault_report");
		jdbc.update("delete from pickup_command");
		jdbc.update("delete from pickup_attempt");
		jdbc.update("delete from payment");
		jdbc.update("delete from telemetry_receipt");
		jdbc.update("delete from usage_period");
		jdbc.update("delete from usage");
		jdbc.update("delete from reservation");
		jdbc.update("delete from deposit_authorization");
		bicycles.deleteAll();
		hubs.deleteAll();
		users.deleteAll();
	}

	private User courier;

	@BeforeEach
	void aBicycleInAHub() {
		clean();
		courier = users.save(new User("Estafeta", "fault-race@example.org", "hash", Role.COURIER));
		Hub hub = hubs.save(new Hub("hub-fault", "Avarias", new BigDecimal("40.6"), new BigDecimal("-8.6"), 2));
		bicycles.save(new Bicycle(BIKE, hub));
	}

	private Long operator() {
		return users.save(new User("Operador", "operator-race@example.org", "hash", Role.OPERATOR)).getId();
	}

	@ParameterizedTest
	@EnumSource(value = BicycleStatus.class, names = {"SUSPEITA_AVARIA", "MANUTENCAO"})
	void onlyRepairAndHealthyTelemetryAllowANewReservation(BicycleStatus initial) {
		FleetTestData.charge(context, BIKE);
		FleetTestData.putInStateOfAnotherFlow(bicycles, BIKE, initial);
		Instant at = Instant.now().minusSeconds(10);
		faults.handle(new VehicleFault(BIKE, "BRAKE_WEAR", false, at));
		assertTheFaultWasHandled();
		assertThat(status()).isEqualTo(initial);
		Long operatorId = operator();
		Long ticketId = tickets.findAll().getFirst().getId();
		ticketService.claim(ticketId, operatorId);
		ticketService.close(ticketId, operatorId, "Travões afinados", "hub-fault");
		assertThat(status()).isEqualTo(BicycleStatus.DISPONIVEL);
		org.assertj.core.api.Assertions.assertThatThrownBy(() -> FleetTestData.reserve(context, courier.getId(), BIKE))
				.hasMessage("A bicicleta já não está elegível para reserva.");
		faults.handle(new VehicleFault(BIKE, null, false, at.plusSeconds(1)));
		FleetTestData.reserve(context, courier.getId(), BIKE);
		assertThat(status()).isEqualTo(BicycleStatus.RESERVADA);
		assertThat(tickets.count()).isOne();
	}

	@ParameterizedTest
	@ValueSource(ints = {1000, 1001})
	void ticketLimitIncludesSeparatorAndOnlyLastClosureReleasesBike(int length) {
		FleetTestData.charge(context, BIKE);
		String suffix = "\nTambém: Travões gastos. Detetado pela telemetria (BRAKE_WEAR).";
		String original = "x".repeat(length - suffix.length());
		Long first = ticketService.create(BIKE, TicketType.AVARIA, original).id();
		Instant at = Instant.now().minusSeconds(10);
		faults.handle(new VehicleFault(BIKE, "BRAKE_WEAR", false, at));
		faults.handle(new VehicleFault(BIKE, null, false, at.plusSeconds(1)));
		var open = tickets.findAll();
		assertThat(open).hasSize(length == 1000 ? 1 : 2);
		assertThat(tickets.findById(first).orElseThrow().getDescription())
				.isEqualTo(length == 1000 ? original + suffix : original);
		Long operatorId = operator();
		for (Ticket ticket : open) {
			assertThat(bicycles.findByFleetId(BIKE).orElseThrow().isFaultBlocked()).isTrue();
			ticketService.claim(ticket.getId(), operatorId);
			ticketService.close(ticket.getId(), operatorId, "Reparada", null, ticket.descriptionVersion());
		}
		FleetTestData.reserve(context, courier.getId(), BIKE);
		assertThat(status()).isEqualTo(BicycleStatus.RESERVADA);
	}

	@Test
	void concurrentFaultsOnRetiredBikeLeaveNoPersistentTrace() throws Exception {
		FleetTestData.putInStateOfAnotherFlow(bicycles, BIKE, BicycleStatus.RETIRADA);
		var barrier = new CyclicBarrier(2);
		Runnable report = () -> faults.handle(new VehicleFault(BIKE, "BATTERY_OVERHEAT", true,
				Instant.now(), java.util.UUID.randomUUID()));
		var first = CompletableFuture.supplyAsync(() -> run(barrier, report));
		var second = CompletableFuture.supplyAsync(() -> run(barrier, report));
		assertThat(first.get(30, TimeUnit.SECONDS)).isEqualTo("ok");
		assertThat(second.get(30, TimeUnit.SECONDS)).isEqualTo("ok");
		assertThat(status()).isEqualTo(BicycleStatus.RETIRADA);
		assertThat(tickets.count()).isZero();
		assertThat(jdbc.queryForObject("select count(*) from fault_occurrence", Integer.class)).isZero();
		assertThat(jdbc.queryForObject("select count(*) from bicycle where fault_blocked or reported_fault is not null "
				+ "or reported_fault_at is not null or reported_fault_id is not null", Integer.class)).isZero();
	}

	@RepeatedTest(3)
	void delayedCriticalFaultConcurrentConfirmationsSettleOnce() throws Exception {
		FleetTestData.startRide(context, courier.getId(), BIKE);
		var id = java.util.UUID.randomUUID();
		Instant at = Instant.now().minusSeconds(10);
		faults.handle(new VehicleFault(BIKE, null, false, at.plusSeconds(1)));
		faults.handle(new VehicleFault(BIKE, "BATTERY_OVERHEAT", true, at, id));
		assertThat(status()).isEqualTo(BicycleStatus.EM_USO);
		var confirmation = new VehicleFault(BIKE, "BATTERY_OVERHEAT", true, at.plusSeconds(2), id);
		var barrier = new CyclicBarrier(2);
		var first = CompletableFuture.supplyAsync(() -> run(barrier, () -> faults.handle(confirmation)));
		var second = CompletableFuture.supplyAsync(() -> run(barrier, () -> faults.handle(confirmation)));
		assertThat(first.get(30, TimeUnit.SECONDS)).isEqualTo("ok");
		assertThat(second.get(30, TimeUnit.SECONDS)).isEqualTo("ok");
		assertThat(status()).isEqualTo(BicycleStatus.SUSPEITA_AVARIA);
		assertTheFaultWasHandled();
		assertThat(jdbc.queryForObject("select count(*) from payment where type = 'RESERVATION_REFUND'", Integer.class))
				.isOne();
		assertThat(jdbc.queryForObject("select status from deposit_authorization", String.class)).isEqualTo("RELEASED");
	}

	/** Ou a viagem é devolvida e cobrada, ou acaba pela avaria sem custo; nunca as duas nem um bloqueio mútuo. */
	@RepeatedTest(5)
	void aReturnAndACriticalFaultSettleTheRideOnlyOnce() throws Exception {
		FleetTestData.startRide(context, courier.getId(), BIKE);

		Object returned = raceWithTheFault(() -> FleetTestData.returnRide(context, courier.getId(), "hub-fault"));

		if (returned instanceof ResponseStatusException refused) {
			assertThat(refused.getStatusCode().value()).isEqualTo(404);
			assertThat(status()).isEqualTo(BicycleStatus.SUSPEITA_AVARIA);
		} else {
			assertThat(returned).isEqualTo("ok");
			assertThat(status()).isEqualTo(BicycleStatus.DISPONIVEL);
		}
		assertThat(jdbc.queryForObject("select status from usage", String.class)).isEqualTo("CONCLUIDA");
		assertThat(jdbc.queryForObject("select status from deposit_authorization", String.class)).isEqualTo("RELEASED");
		assertThat(jdbc.queryForObject("select count(*) from payment where type = 'RESERVATION_REFUND'", Integer.class))
				.isEqualTo(1);
		assertTheFaultWasHandled();
	}

	/** Uma reserva feita no mesmo instante ou é recusada ou é cancelada: a bicicleta avariada nunca fica reservada. */
	@RepeatedTest(5)
	void aReservationNeverSurvivesTheFault() throws Exception {
		FleetTestData.charge(context, BIKE);

		raceWithTheFault(() -> FleetTestData.reserve(context, courier.getId(), BIKE));

		assertThat(status()).isEqualTo(BicycleStatus.DISPONIVEL);
		assertThat(jdbc.queryForObject("select count(*) from reservation where status = 'ATIVA'", Integer.class)).isZero();
		assertThat(jdbc.queryForObject("select count(*) from deposit_authorization where status = 'AUTHORIZED'",
				Integer.class)).isZero();
		assertTheFaultWasHandled();
	}

	private void assertTheFaultWasHandled() {
		assertThat(bicycles.findByFleetId(BIKE).orElseThrow().isFaultBlocked()).isTrue();
		assertThat(tickets.count()).isEqualTo(1);
	}

	private BicycleStatus status() {
		return bicycles.findByFleetId(BIKE).orElseThrow().getStatus();
	}

	/** Corre a ação do estafeta contra a avaria, que depois se repete na leitura seguinte. Devolve "ok" ou o erro. */
	private Object raceWithTheFault(Runnable courierAction) throws Exception {
		CyclicBarrier start = new CyclicBarrier(2);
		var action = CompletableFuture.supplyAsync(() -> run(start, courierAction));
		var fault = CompletableFuture.supplyAsync(() -> run(start, this::theBicycleReportsTheFault));

		assertThat(fault.get(30, TimeUnit.SECONDS)).isEqualTo("ok");
		Object result = action.get(30, TimeUnit.SECONDS);
		theBicycleReportsTheFault();
		return result;
	}

	private void theBicycleReportsTheFault() {
		faults.handle(new VehicleFault(BIKE, "BATTERY_OVERHEAT", true, Instant.now()));
	}

	private static Object run(CyclicBarrier start, Runnable action) {
		try {
			start.await(10, TimeUnit.SECONDS);
			action.run();
			return "ok";
		} catch (Exception e) {
			return e;
		}
	}
}
