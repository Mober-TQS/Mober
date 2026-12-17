package pt.ua.tqs.mober.maintenance;

import java.math.BigDecimal;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.RepeatedTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

import pt.ua.tqs.mober.TestDatabaseConfig;
import pt.ua.tqs.mober.fleet.Bicycle;
import pt.ua.tqs.mober.fleet.BicycleRepository;
import pt.ua.tqs.mober.fleet.BicycleStatus;
import pt.ua.tqs.mober.fleet.FleetTestData;
import pt.ua.tqs.mober.fleet.Hub;
import pt.ua.tqs.mober.fleet.HubRepository;
import pt.ua.tqs.mober.user.Role;
import pt.ua.tqs.mober.user.User;
import pt.ua.tqs.mober.user.UserRepository;

import static org.assertj.core.api.Assertions.assertThat;

/** BR-EST08-07 em PostgreSQL: o estafeta carrega duas vezes em "reportar". */
@SpringBootTest
@Import({TestDatabaseConfig.class, pt.ua.tqs.mober.fleet.PickupMqttTestConfig.class})
class FaultReportConcurrencyIT {

	@Autowired
	FaultReportService service;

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
	@BeforeEach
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

	@RepeatedTest(3)
	void twoSimultaneousReportsCreateOnlyOneTicket() throws Exception {
		User courier = users.save(new User("Estafeta", "fault-race@example.org", "hash", Role.COURIER));
		Hub hub = hubs.save(new Hub("hub-fault", "Avarias", new BigDecimal("40.6"), new BigDecimal("-8.6"), 2));
		bicycles.save(new Bicycle("bike-fault", hub));
		FleetTestData.startRide(context, courier.getId(), "bike-fault");
		CyclicBarrier start = new CyclicBarrier(2);

		var requests = Stream.generate(() -> CompletableFuture.supplyAsync(() -> report(start, courier.getId())))
				.limit(2).toList();

		Object first = requests.get(0).get(30, TimeUnit.SECONDS);
		Object second = requests.get(1).get(30, TimeUnit.SECONDS);
		assertThat(Stream.of(first, second)).hasAtLeastOneElementOfType(FaultReportService.FaultReportView.class)
				.hasAtLeastOneElementOfType(TicketException.Conflict.class);
		assertThat(tickets.count()).isEqualTo(1);
		assertThat(jdbc.queryForObject("select count(*) from fault_report", Integer.class)).isEqualTo(1);
		assertThat(bicycles.findByFleetId("bike-fault").orElseThrow().getStatus())
				.isEqualTo(BicycleStatus.SUSPEITA_AVARIA);
	}

	/** O reporte aceite ou a exceção que o impediu. */
	private Object report(CyclicBarrier start, Long courierId) {
		try {
			start.await(10, TimeUnit.SECONDS);
			return service.report(courierId, "Travões", null, null);
		} catch (Exception e) {
			return e;
		}
	}
}
