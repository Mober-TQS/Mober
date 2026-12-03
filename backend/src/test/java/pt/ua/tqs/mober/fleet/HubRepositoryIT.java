package pt.ua.tqs.mober.fleet;

import java.math.BigDecimal;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;

import pt.ua.tqs.mober.TestDatabaseConfig;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * BR-INV-01 e BR-INV-02 no motor de produção: as restrições unique são a última defesa quando dois pedidos passam
 * as verificações do serviço ao mesmo tempo. Correm no PostgreSQL (Testcontainers) e não no H2, porque o que se
 * quer provar é que estas restrições existem na base que vai para produção. Não é preciso simular a corrida: basta
 * provar a restrição (a tradução da violação para 409 está em {@code FleetServiceTest}).
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(TestDatabaseConfig.class)
class HubRepositoryIT {

	private static final BigDecimal LAT = new BigDecimal("40.6");
	private static final BigDecimal LON = new BigDecimal("-8.6");

	@Autowired
	HubRepository hubs;

	@Autowired
	BicycleRepository bicycles;

	@Test
	void theDatabaseRejectsTwoHubNamesThatDifferOnlyInCase() {
		hubs.saveAndFlush(new Hub("hub-1", "Forum Aveiro", LAT, LON, 3));

		assertThatThrownBy(() -> hubs.saveAndFlush(new Hub("hub-2", "FORUM AVEIRO", LAT, LON, 3)))
				.isInstanceOf(DataIntegrityViolationException.class);
	}

	@Test
	void theDatabaseRejectsTwoHubsWithTheSameIdentifier() {
		hubs.saveAndFlush(new Hub("hub-forum", "Forum Aveiro", LAT, LON, 3));

		assertThatThrownBy(() -> hubs.saveAndFlush(new Hub("hub-forum", "Outro nome", LAT, LON, 3)))
				.isInstanceOf(DataIntegrityViolationException.class);
	}

	@Test
	void theDatabaseRejectsTwoBicyclesWithTheSameFleetId() {
		Hub hub = hubs.saveAndFlush(new Hub("hub-forum", "Forum Aveiro", LAT, LON, 3));
		bicycles.saveAndFlush(new Bicycle("mober-bike-0001", hub));

		assertThatThrownBy(() -> bicycles.saveAndFlush(new Bicycle("mober-bike-0001", hub)))
				.isInstanceOf(DataIntegrityViolationException.class);
	}
}
