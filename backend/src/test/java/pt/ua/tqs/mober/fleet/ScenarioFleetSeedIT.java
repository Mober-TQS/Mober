package pt.ua.tqs.mober.fleet;

import java.io.IOException;
import java.math.BigDecimal;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

import pt.ua.tqs.mober.TestDatabaseConfig;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * O cenário do simulador cria hubs e bicicletas com as mesmas regras da API. Corre em PostgreSQL com o bean real,
 * porque também se quer provar que uma recusa não desfaz o que já foi criado (transações verdadeiras).
 */
@SpringBootTest(properties = "mober.seed.scenario=classpath:scenarios/seed-test.yml")
@Import(TestDatabaseConfig.class)
@ExtendWith(OutputCaptureExtension.class)
class ScenarioFleetSeedIT {

	private static final BigDecimal LAT = new BigDecimal("40.6");
	private static final BigDecimal LON = new BigDecimal("-8.6");

	@Autowired
	ScenarioFleetSeed seed;

	@Autowired
	FleetService service;

	@Autowired
	HubRepository hubs;

	@Autowired
	BicycleRepository bicycles;

	@Autowired
	JdbcTemplate jdbc;

	/** Antes de cada teste, para apagar o que o seed criou no arranque da aplicação. */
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

	@Test
	void runningTwiceCreatesEverythingOnceWithoutWarnings(CapturedOutput output) throws IOException {
		runSeed();
		runSeed();

		assertThat(hubs.findAll()).extracting(Hub::getIdentifier).containsExactlyInAnyOrder("hub-forum", "hub-cais");
		assertThat(bicycles.findAll()).extracting(Bicycle::getFleetId)
				.containsExactlyInAnyOrder("bike-forum-1", "bike-forum-2", "bike-cais-1");
		assertThat(output).doesNotContain("do cenário não criad");
	}

	@Test
	void aHubWhoseNameBelongsToAnotherHubIsSkippedWithAWarning(CapturedOutput output) throws IOException {
		service.createHub("forum", "Forum Aveiro", LAT, LON, 8);

		runSeed();

		assertThat(bicycles.findAll()).extracting(Bicycle::getFleetId).containsExactly("bike-cais-1");
		assertThat(output)
				.contains("Hub hub-forum do cenário não criado: Já existe um hub com este nome")
				.contains("Bicicleta bike-forum-1 do cenário não criada (hub hub-forum): Hub não encontrado");
	}

	@Test
	void noBicycleIsCreatedInAnInactiveHub(CapturedOutput output) throws IOException {
		service.createHub("hub-forum", "Forum Aveiro", LAT, LON, 8);
		Hub forum = hubs.findByIdentifier("hub-forum").orElseThrow();
		forum.deactivate();
		hubs.save(forum);

		runSeed();

		assertThat(bicycles.findAll()).extracting(Bicycle::getFleetId).containsExactly("bike-cais-1");
		assertThat(output).contains("Bicicleta bike-forum-1 do cenário não criada (hub hub-forum): O hub está inativo");
	}

	@Test
	void aHubNeverGoesOverCapacityAndTheRestOfTheScenarioIsStillCreated(CapturedOutput output) throws IOException {
		service.createHub("hub-forum", "Forum Aveiro", LAT, LON, 1);

		runSeed();

		assertThat(bicycles.findAll()).extracting(Bicycle::getFleetId)
				.containsExactlyInAnyOrder("bike-forum-1", "bike-cais-1");
		assertThat(output)
				.contains("Bicicleta bike-forum-2 do cenário não criada (hub hub-forum): O hub não tem vagas livres");
	}

	private void runSeed() throws IOException {
		seed.run(new DefaultApplicationArguments());
	}
}
