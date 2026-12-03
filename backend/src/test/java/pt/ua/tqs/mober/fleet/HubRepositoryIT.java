package pt.ua.tqs.mober.fleet;

import java.math.BigDecimal;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;

import pt.ua.tqs.mober.TestDatabaseConfig;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * BR-INV-01 na base de dados: as restrições unique são a última defesa quando dois pedidos passam as verificações
 * do serviço ao mesmo tempo. Não é preciso simular a corrida: basta provar que a restrição existe
 * (a tradução da violação para 409 está em {@code FleetServiceTest}).
 */
@SpringBootTest
@Import(TestDatabaseConfig.class)
class HubRepositoryIT {

	private static final BigDecimal LAT = new BigDecimal("40.6");
	private static final BigDecimal LON = new BigDecimal("-8.6");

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
	void theDatabaseRejectsTwoHubNamesThatDifferOnlyInCase() {
		hubs.saveAndFlush(new Hub("hub-1", "Forum Aveiro", LAT, LON, 3));

		assertThatThrownBy(() -> hubs.saveAndFlush(new Hub("hub-2", "FORUM AVEIRO", LAT, LON, 3)))
				.isInstanceOf(DataIntegrityViolationException.class);
		assertThat(hubs.count()).isEqualTo(1);
	}

	@Test
	void theDatabaseRejectsTwoHubsWithTheSameIdentifier() {
		hubs.saveAndFlush(new Hub("hub-forum", "Forum Aveiro", LAT, LON, 3));

		assertThatThrownBy(() -> hubs.saveAndFlush(new Hub("hub-forum", "Outro nome", LAT, LON, 3)))
				.isInstanceOf(DataIntegrityViolationException.class);
		assertThat(hubs.count()).isEqualTo(1);
	}
}
