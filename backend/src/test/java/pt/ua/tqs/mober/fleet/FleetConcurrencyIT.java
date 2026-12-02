package pt.ua.tqs.mober.fleet;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.IntFunction;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import pt.ua.tqs.mober.TestDatabaseConfig;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * BR-INV-04 em PostgreSQL real: pedidos simultâneos nunca ultrapassam a capacidade do hub,
 * e as restrições unique protegem o nome do hub. Um H2 não reproduz de forma fiável o bloqueio de linhas.
 */
@SpringBootTest
@Import(TestDatabaseConfig.class)
class FleetConcurrencyIT {

	private static final BigDecimal LAT = new BigDecimal("40.6");
	private static final BigDecimal LON = new BigDecimal("-8.6");

	@Autowired
	FleetService service;

	@Autowired
	HubRepository hubs;

	@Autowired
	BicycleRepository bicycles;

	@BeforeEach
	@AfterEach
	void clean() {
		bicycles.deleteAll();
		hubs.deleteAll();
	}

	@Test
	void onlyOneOfManyConcurrentRegistrationsTakesTheLastSlot() throws Exception {
		service.createHub("hub-forum", "Forum Aveiro", LAT, LON, 1);

		List<Outcome> outcomes = runConcurrently(10,
				i -> () -> service.registerBicycle("mober-bike-%04d".formatted(i), "hub-forum"));

		assertThat(successes(outcomes)).isEqualTo(1);
		assertThat(conflicts(outcomes)).isEqualTo(9);
		assertThat(bicycles.countByCurrentHub(hubs.findByIdentifier("hub-forum").orElseThrow())).isEqualTo(1);
	}

	@Test
	void concurrentRegistrationsFillExactlyTheCapacity() throws Exception {
		service.createHub("hub-forum", "Forum Aveiro", LAT, LON, 3);

		List<Outcome> outcomes = runConcurrently(12,
				i -> () -> service.registerBicycle("mober-bike-%04d".formatted(i), "hub-forum"));

		assertThat(successes(outcomes)).isEqualTo(3);
		assertThat(service.getHub("hub-forum").freeSlots()).isZero();
	}

	@Test
	void concurrentActivationsAlsoRespectTheCapacity() throws Exception {
		service.createHub("hub-origem", "Origem", LAT, LON, 6);
		service.createHub("hub-pequeno", "Pequeno", LAT, LON, 1);
		for (int i = 0; i < 6; i++) {
			String fleetId = "mober-bike-%04d".formatted(i);
			service.registerBicycle(fleetId, "hub-origem");
			service.changeStatus(fleetId, BicycleStatus.MANUTENCAO, null);
		}

		List<Outcome> outcomes = runConcurrently(6, i -> () -> service
				.changeStatus("mober-bike-%04d".formatted(i), BicycleStatus.DISPONIVEL, "hub-pequeno"));

		assertThat(successes(outcomes)).isEqualTo(1);
		assertThat(conflicts(outcomes)).isEqualTo(5);
		assertThat(service.getHub("hub-pequeno").freeSlots()).isZero();
	}

	@Test
	void hubNamesAreUniqueIgnoringCaseEvenWhenCreatedAtTheSameTime() throws Exception {
		List<Outcome> outcomes = runConcurrently(2, i -> () -> service.createHub("hub-" + i,
				i == 0 ? "Forum Aveiro" : "FORUM AVEIRO", LAT, LON, 3));

		assertThat(successes(outcomes)).isEqualTo(1);
		assertThat(conflicts(outcomes)).isEqualTo(1);
		assertThat(hubs.count()).isEqualTo(1);
	}

	private record Outcome(Throwable error) {
	}

	private static long successes(List<Outcome> outcomes) {
		return outcomes.stream().filter(outcome -> outcome.error() == null).count();
	}

	/** Qualquer erro que não seja um 409 faz o teste falhar. */
	private static long conflicts(List<Outcome> outcomes) {
		return outcomes.stream()
				.filter(outcome -> outcome.error() instanceof ResponseStatusException e
						&& e.getStatusCode().isSameCodeAs(HttpStatus.CONFLICT))
				.count();
	}

	/** Lança as tarefas todas ao mesmo tempo, para maximizar a concorrência. */
	private static List<Outcome> runConcurrently(int tasks, IntFunction<Callable<?>> task)
			throws Exception {
		ExecutorService executor = Executors.newFixedThreadPool(tasks);
		CountDownLatch ready = new CountDownLatch(tasks);
		CountDownLatch go = new CountDownLatch(1);
		try {
			List<Future<Outcome>> futures = new ArrayList<>();
			for (int i = 0; i < tasks; i++) {
				Callable<?> action = task.apply(i);
				futures.add(executor.submit(() -> {
					ready.countDown();
					go.await();
					try {
						action.call();
						return new Outcome(null);
					} catch (Exception e) {
						return new Outcome(e);
					}
				}));
			}
			ready.await();
			go.countDown();
			List<Outcome> outcomes = new ArrayList<>();
			for (Future<Outcome> future : futures) {
				outcomes.add(future.get(30, TimeUnit.SECONDS));
			}
			return outcomes;
		} finally {
			executor.shutdownNow();
		}
	}
}
