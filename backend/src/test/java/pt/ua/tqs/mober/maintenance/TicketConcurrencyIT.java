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
import org.springframework.jdbc.core.JdbcTemplate;

import pt.ua.tqs.mober.TestDatabaseConfig;
import pt.ua.tqs.mober.fleet.Bicycle;
import pt.ua.tqs.mober.fleet.BicycleRepository;
import pt.ua.tqs.mober.fleet.Hub;
import pt.ua.tqs.mober.fleet.HubRepository;
import pt.ua.tqs.mober.user.Role;
import pt.ua.tqs.mober.user.User;
import pt.ua.tqs.mober.user.UserRepository;

import static org.assertj.core.api.Assertions.assertThat;

/** BR-MAN-03, BR-MAN-10 e BR-MAN-17 em PostgreSQL: criação, assunção e fecho simultâneos de tickets. */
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

	@Autowired
	JdbcTemplate jdbc;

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

	@RepeatedTest(3)
	void twoSimultaneousClosesOfTheSameTicketOnlyOneSucceeds() throws Exception {
		Hub hub = hubs.save(new Hub("hub-close", "Close", new BigDecimal("40.6"), new BigDecimal("-8.6"), 2));
		bicycles.save(new Bicycle("bike-close", hub));
		Long ticketId = service.create("bike-close", TicketType.AVARIA, "Travões").id();
		User operator = users.save(new User("Op", "op-close@mober.test", "hash", Role.OPERATOR));
		service.claim(ticketId, operator.getId());
		CyclicBarrier start = new CyclicBarrier(2);

		var requests = Stream.generate(() -> CompletableFuture.supplyAsync(() -> close(start, ticketId, operator.getId())))
				.limit(2).toList();

		Object first = requests.get(0).get(30, TimeUnit.SECONDS);
		Object second = requests.get(1).get(30, TimeUnit.SECONDS);
		assertThat(Stream.of(first, second)).hasAtLeastOneElementOfType(TicketService.TicketView.class)
				.hasAtLeastOneElementOfType(TicketException.Conflict.class);
		assertThat(tickets.findById(ticketId).orElseThrow().getStatus()).isEqualTo(TicketStatus.CONCLUIDO);
		assertThat(bicycles.findByFleetId("bike-close").orElseThrow().isFaultBlocked()).isFalse();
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

	private Object close(CyclicBarrier start, Long ticketId, Long operatorId) {
		try {
			start.await(10, TimeUnit.SECONDS);
			return service.close(ticketId, operatorId, "Travões afinados", null);
		} catch (Exception e) {
			return e;
		}
	}
}
