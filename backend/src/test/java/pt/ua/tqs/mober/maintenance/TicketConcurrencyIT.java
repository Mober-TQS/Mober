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
import org.springframework.context.annotation.Import;

import pt.ua.tqs.mober.TestDatabaseConfig;
import pt.ua.tqs.mober.fleet.Bicycle;
import pt.ua.tqs.mober.fleet.BicycleRepository;
import pt.ua.tqs.mober.fleet.Hub;
import pt.ua.tqs.mober.fleet.HubRepository;

import static org.assertj.core.api.Assertions.assertThat;

/** BR-MAN-03 em PostgreSQL: dois administradores criam o mesmo ticket ao mesmo tempo. */
@SpringBootTest
@Import(TestDatabaseConfig.class)
class TicketConcurrencyIT {

	@Autowired
	TicketService service;

	@Autowired
	TicketRepository tickets;

	@Autowired
	BicycleRepository bicycles;

	@Autowired
	HubRepository hubs;

	@BeforeEach
	@AfterEach
	void clean() {
		tickets.deleteAll();
		bicycles.deleteAll();
		hubs.deleteAll();
	}

	@RepeatedTest(10)
	void twoSimultaneousRequestsCreateOnlyOneTicket() throws Exception {
		Hub hub = hubs.save(new Hub("hub-ticket", "Tickets", new BigDecimal("40.6"), new BigDecimal("-8.6"), 2));
		bicycles.save(new Bicycle("bike-ticket", hub));
		CyclicBarrier start = new CyclicBarrier(2);

		var requests = Stream.generate(() -> CompletableFuture.supplyAsync(() -> create(start))).limit(2).toList();

		Object first = requests.get(0).get(30, TimeUnit.SECONDS);
		Object second = requests.get(1).get(30, TimeUnit.SECONDS);
		assertThat(Stream.of(first, second)).hasAtLeastOneElementOfType(TicketService.TicketView.class)
				.hasAtLeastOneElementOfType(TicketException.Conflict.class);
		assertThat(tickets.count()).isEqualTo(1);
		assertThat(bicycles.findByFleetId("bike-ticket").orElseThrow().isFaultBlocked()).isTrue();
	}

	/** O ticket criado ou a exceção que o impediu. */
	private Object create(CyclicBarrier start) {
		try {
			start.await(10, TimeUnit.SECONDS);
			return service.create("bike-ticket", TicketType.AVARIA, "Travões");
		} catch (Exception e) {
			return e;
		}
	}
}
