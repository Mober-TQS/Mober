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

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.RepeatedTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

import pt.ua.tqs.mober.TestDatabaseConfig;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Corridas reais de inventário, em PostgreSQL (Testcontainers; um H2 não reproduz o bloqueio de linhas).
 *
 * <p>Dois pedidos chegam para provar uma corrida: com mais, o teste só fica mais lento. A corrida mais frequente
 * no negócio será a devolução de duas bicicletas para a última vaga de um hub (Modelo.md, secção 2); quando esse
 * fluxo existir, deve ocupar a vaga com {@code FleetService.placeInHub} e ganhar aqui o seu teste.
 * Os testes são repetidos porque uma corrida que não se sobrepõe numa execução pode sobrepor-se na seguinte.
 *
 * <p>Os erros aceites são só as regras de inventário esperadas: outra exceção (por exemplo, uma violação de
 * integridade da base que chegasse ao cliente como 500) é um defeito e faz o teste falhar.
 */
@SpringBootTest
@Import(TestDatabaseConfig.class)
class FleetConcurrencyIT {

	private static final BigDecimal LAT = new BigDecimal("40.6");
	private static final BigDecimal LON = new BigDecimal("-8.6");
	private static final int REPETITIONS = 10;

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

	/**
	 * BR-INV-04: o administrador regista uma bicicleta nova no hub ao mesmo tempo que uma bicicleta reparada
	 * é recolocada no mesmo hub. Só uma pode ficar com a última vaga.
	 */
	@RepeatedTest(REPETITIONS)
	void aRegistrationAndAnActivationCannotBothTakeTheLastSlot() throws Exception {
		service.createHub("hub-oficina", "Oficina", LAT, LON, 1);
		service.createHub("hub-forum", "Forum Aveiro", LAT, LON, 1);
		service.registerBicycle("mober-bike-0001", "hub-oficina");
		service.changeStatus("mober-bike-0001", BicycleStatus.MANUTENCAO, null);

		List<Outcome> outcomes = runAtTheSameTime(
				() -> service.registerBicycle("mober-bike-0002", "hub-forum"),
				() -> service.changeStatus("mober-bike-0001", BicycleStatus.DISPONIVEL, "hub-forum"));

		assertThat(outcomes).filteredOn(Outcome::succeeded).hasSize(1);
		assertThat(outcomes).filteredOn(outcome -> !outcome.succeeded())
				.singleElement()
				.satisfies(outcome -> assertThat(outcome.error()).isInstanceOf(FleetException.HubFull.class));
		assertThat(service.getHub("hub-forum").freeSlots()).isZero();
	}

	/**
	 * BR-INV-07: um administrador retira a bicicleta enquanto outro a desativa. Em qualquer ordem válida a
	 * bicicleta acaba {@code RETIRADA} (retirar a partir de MANUTENCAO é permitido; desativar depois de retirar
	 * não é). Sem bloqueio, as duas leem DISPONIVEL e a última escrita podia "ressuscitar" uma bicicleta retirada.
	 */
	@RepeatedTest(REPETITIONS)
	void aRetirementIsNeverUndoneByAConcurrentDeactivation() throws Exception {
		service.createHub("hub-forum", "Forum Aveiro", LAT, LON, 1);
		service.registerBicycle("mober-bike-0001", "hub-forum");

		List<Outcome> outcomes = runAtTheSameTime(
				() -> service.changeStatus("mober-bike-0001", BicycleStatus.RETIRADA, null),
				() -> service.changeStatus("mober-bike-0001", BicycleStatus.MANUTENCAO, null));

		assertThat(outcomes).allSatisfy(outcome -> {
			if (!outcome.succeeded()) {
				assertThat(outcome.error()).isInstanceOf(FleetException.InvalidTransition.class);
			}
		});
		assertThat(service.getBicycle("mober-bike-0001").status()).isEqualTo(BicycleStatus.RETIRADA);
		assertThat(service.getHub("hub-forum").freeSlots()).isEqualTo(1);
	}

	private record Outcome(Throwable error) {
		boolean succeeded() {
			return error == null;
		}
	}

	/** Lança as tarefas ao mesmo tempo, depois de todas estarem prontas, para maximizar a sobreposição. */
	private static List<Outcome> runAtTheSameTime(Callable<?>... tasks) throws Exception {
		ExecutorService executor = Executors.newFixedThreadPool(tasks.length);
		CountDownLatch ready = new CountDownLatch(tasks.length);
		CountDownLatch go = new CountDownLatch(1);
		try {
			List<Future<Outcome>> futures = new ArrayList<>();
			for (Callable<?> task : tasks) {
				futures.add(executor.submit(() -> {
					ready.countDown();
					go.await();
					try {
						task.call();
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
