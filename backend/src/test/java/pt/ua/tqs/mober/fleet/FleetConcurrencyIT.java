package pt.ua.tqs.mober.fleet;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicInteger;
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
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

import pt.ua.tqs.mober.TestDatabaseConfig;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Corridas reais de inventário, em PostgreSQL (Testcontainers; um H2 não reproduz o bloqueio de linhas).
 *
 * <p>Dois pedidos chegam para provar uma corrida: com mais, o teste só fica mais lento. A corrida mais frequente
 * no negócio será a devolução de duas bicicletas para a última vaga de um hub (Modelo.md, secção 2); quando esse
 * fluxo existir, deve ocupar a vaga com {@code FleetService.placeInHub} e ganhar aqui o seu teste. O rebalanceamento
 * (US-OP-03) já o faz: mover duas bicicletas para a última vaga é a mesma corrida.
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

	@Autowired
	FleetTelemetry telemetry;

	@Autowired
	TransactionTemplate transactions;

	@Autowired
	JdbcTemplate jdbc;

	@RepeatedTest(REPETITIONS)
	void simultaneousDeliveriesApplyOnce() throws Exception {
		service.createHub("hub-forum", "Forum", LAT, LON, 1);
		service.registerBicycle("bike-114", "hub-forum");
		var reading = new TelemetryReading("bike-114", BigDecimal.TEN, Instant.now());
		var accepted = new AtomicInteger();
		Callable<Integer> deliver = () -> telemetry.record(reading) ? accepted.incrementAndGet() : 0;
		assertThat(runAtTheSameTime(deliver, deliver)).allMatch(Outcome::succeeded);
		assertThat(accepted.get()).isEqualTo(1);
		assertThat(bicycles.findByFleetId("bike-114").orElseThrow().batteryAlert()).isEqualTo(BatteryAlert.LOW);
	}

	@Test
	void rollingBackAReadingAllowsRedelivery() {
		service.createHub("hub-forum", "Forum", LAT, LON, 1);
		service.registerBicycle("bike-114", "hub-forum");
		var reading = new TelemetryReading("bike-114", BigDecimal.TEN, Instant.now());
		transactions.executeWithoutResult(status -> {
			assertThat(telemetry.record(reading)).isTrue();
			bicycles.flush();
			status.setRollbackOnly();
		});
		assertThat(bicycles.findByFleetId("bike-114").orElseThrow().getBatteryPercent()).isNull();
		assertThat(telemetry.record(reading)).isTrue();
	}

	@BeforeEach
	@AfterEach
	void clean() {
		jdbc.update("delete from maintenance_ticket");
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
		assertThat(hub("hub-forum").freeSlots()).isZero();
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
		assertThat(bicycle("mober-bike-0001").status()).isEqualTo(BicycleStatus.RETIRADA);
		assertThat(hub("hub-forum").freeSlots()).isEqualTo(1);
	}

	/**
	 * BR-INV-04 e BR-INV-11: dois operadores movem bicicletas diferentes para a última vaga do mesmo hub. Só uma
	 * entra; a outra fica onde estava. Sem o bloqueio do hub de destino as duas contavam a mesma ocupação.
	 */
	@RepeatedTest(REPETITIONS)
	void twoOperatorsCannotMoveTwoBicyclesIntoTheLastSlot() throws Exception {
		service.createHub("hub-origem", "Origem", LAT, LON, 2);
		service.createHub("hub-destino", "Destino", LAT, LON, 1);
		service.registerBicycle("mober-bike-0001", "hub-origem");
		service.registerBicycle("mober-bike-0002", "hub-origem");

		List<Outcome> outcomes = runAtTheSameTime(
				() -> service.moveBicycle("mober-bike-0001", "hub-origem", "hub-destino"),
				() -> service.moveBicycle("mober-bike-0002", "hub-origem", "hub-destino"));

		assertThat(outcomes).filteredOn(Outcome::succeeded).hasSize(1);
		assertThat(outcomes).filteredOn(outcome -> !outcome.succeeded())
				.singleElement()
				.satisfies(outcome -> assertThat(outcome.error()).isInstanceOf(FleetException.HubFull.class));
		assertThat(hub("hub-destino").occupied()).isEqualTo(1);
		assertThat(hub("hub-origem").occupied()).isEqualTo(1);
	}

	/**
	 * BR-INV-11: dois operadores movem a mesma bicicleta para hubs diferentes ao mesmo tempo. Só o primeiro
	 * movimento vale; o segundo vê a bicicleta já fora da origem que indicou. Sem o bloqueio da bicicleta os dois
	 * eram aceites e o segundo sobrepunha-se ao primeiro sem ninguém dar por isso.
	 */
	@RepeatedTest(REPETITIONS)
	void twoOperatorsCannotMoveTheSameBicycleToDifferentHubs() throws Exception {
		service.createHub("hub-origem", "Origem", LAT, LON, 1);
		service.createHub("hub-b", "B", LAT, LON, 1);
		service.createHub("hub-c", "C", LAT, LON, 1);
		service.registerBicycle("mober-bike-0001", "hub-origem");

		List<Outcome> outcomes = runAtTheSameTime(
				() -> service.moveBicycle("mober-bike-0001", "hub-origem", "hub-b"),
				() -> service.moveBicycle("mober-bike-0001", "hub-origem", "hub-c"));

		assertThat(outcomes).filteredOn(Outcome::succeeded).hasSize(1);
		assertThat(outcomes).filteredOn(outcome -> !outcome.succeeded())
				.singleElement()
				.satisfies(outcome -> assertThat(outcome.error()).isInstanceOf(FleetException.LocationMismatch.class));
		long occupied = hub("hub-origem").occupied() + hub("hub-b").occupied()
				+ hub("hub-c").occupied();
		assertThat(occupied).isEqualTo(1);
	}

	/**
	 * BR-INV-12: um operador regista a bateria enquanto um administrador retira a bicicleta. A bicicleta acaba
	 * sempre {@code RETIRADA} e fora de qualquer hub: o Hibernate grava a linha inteira, por isso sem o bloqueio
	 * da bicicleta o registo da bateria podia devolver-lhe o estado e o hub antigos.
	 */
	@RepeatedTest(REPETITIONS)
	void aBatteryRecordIsNeverUndoneByAConcurrentRetirement() throws Exception {
		service.createHub("hub-forum", "Forum Aveiro", LAT, LON, 1);
		service.registerBicycle("mober-bike-0001", "hub-forum");

		List<Outcome> outcomes = runAtTheSameTime(
				() -> service.recordBattery("mober-bike-0001", 80),
				() -> service.changeStatus("mober-bike-0001", BicycleStatus.RETIRADA, null));

		assertThat(outcomes).allSatisfy(outcome -> {
			if (!outcome.succeeded()) {
				assertThat(outcome.error()).isInstanceOf(FleetException.NotAvailable.class);
			}
		});
		assertThat(bicycle("mober-bike-0001").status()).isEqualTo(BicycleStatus.RETIRADA);
		assertThat(bicycle("mober-bike-0001").hubIdentifier()).isNull();
		assertThat(hub("hub-forum").freeSlots()).isEqualTo(1);
	}

	/**
	 * BR-INV-11: A→B e B→A ao mesmo tempo, ambos com vaga. Os dois são aceites e nenhum fica à espera do outro:
	 * a origem nunca é bloqueada, por isso não há bloqueios cruzados (um impasse faria a base abortar um deles).
	 */
	@RepeatedTest(REPETITIONS)
	void crossedMovesBetweenTwoHubsAreBothAccepted() throws Exception {
		service.createHub("hub-a", "A", LAT, LON, 2);
		service.createHub("hub-b", "B", LAT, LON, 2);
		service.registerBicycle("mober-bike-0001", "hub-a");
		service.registerBicycle("mober-bike-0002", "hub-b");

		List<Outcome> outcomes = runAtTheSameTime(
				() -> service.moveBicycle("mober-bike-0001", "hub-a", "hub-b"),
				() -> service.moveBicycle("mober-bike-0002", "hub-b", "hub-a"));

		assertThat(outcomes).allMatch(Outcome::succeeded);
		assertThat(bicycle("mober-bike-0001").hubIdentifier()).isEqualTo("hub-b");
		assertThat(bicycle("mober-bike-0002").hubIdentifier()).isEqualTo("hub-a");
	}

	/** A API só lista hubs: o hub com este identificador, tal como aparece na listagem. */
	private FleetService.HubView hub(String identifier) {
		return service.listHubs().stream().filter(hub -> hub.identifier().equals(identifier)).findFirst().orElseThrow();
	}

	private FleetService.BicycleView bicycle(String fleetId) {
		return service.listBicycles(null, null).stream().filter(bike -> bike.fleetId().equals(fleetId)).findFirst()
				.orElseThrow();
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
