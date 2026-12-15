package pt.ua.tqs.mober.maintenance;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.RepeatedTest;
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
