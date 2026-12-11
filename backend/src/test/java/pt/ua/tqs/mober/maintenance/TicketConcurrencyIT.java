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
import pt.ua.tqs.mober.user.Role;
import pt.ua.tqs.mober.user.User;
import pt.ua.tqs.mober.user.UserRepository;

import static org.assertj.core.api.Assertions.assertThat;

/** BR-MAN-03 e BR-MAN-10 em PostgreSQL: criação e assunção simultânea de tickets. */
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

	@Autowired
	UserRepository users;

	@BeforeEach
	@AfterEach
	void clean() {
		tickets.deleteAll();
		bicycles.deleteAll();
		hubs.deleteAll();
		users.deleteAll();
	}

	@RepeatedTest(3)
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

	@RepeatedTest(3)
	void twoOperatorsClaimingTheSameTicketOnlyOneSucceeds() throws Exception {
		Hub hub = hubs.save(new Hub("hub-claim", "Claim", new BigDecimal("40.6"), new BigDecimal("-8.6"), 2));
		bicycles.save(new Bicycle("bike-claim", hub));
		var created = service.create("bike-claim", TicketType.AVARIA, "Pneu furado");
		User op1 = users.save(new User("Op 1", "op1-claim@mober.test", "hash", Role.OPERATOR));
		User op2 = users.save(new User("Op 2", "op2-claim@mober.test", "hash", Role.OPERATOR));
		CyclicBarrier start = new CyclicBarrier(2);

		var f1 = CompletableFuture.supplyAsync(() -> claim(start, created.id(), op1.getId()));
		var f2 = CompletableFuture.supplyAsync(() -> claim(start, created.id(), op2.getId()));

		Object first = f1.get(30, TimeUnit.SECONDS);
		Object second = f2.get(30, TimeUnit.SECONDS);
		assertThat(Stream.of(first, second)).hasAtLeastOneElementOfType(TicketService.TicketView.class)
				.hasAtLeastOneElementOfType(TicketException.Conflict.class);
		Ticket persisted = tickets.findAllWithDetails().get(0);
		assertThat(persisted.getStatus()).isEqualTo(TicketStatus.EM_CURSO);
		assertThat(persisted.getAssignee().getId()).isIn(op1.getId(), op2.getId());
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

	private Object claim(CyclicBarrier start, Long ticketId, Long operatorId) {
		try {
			start.await(10, TimeUnit.SECONDS);
			return service.claim(ticketId, operatorId);
		} catch (Exception e) {
			return e;
		}
	}
}
