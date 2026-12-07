package pt.ua.tqs.mober.fleet;

import java.math.BigDecimal;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jpa.test.autoconfigure.TestEntityManager;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Consultas do repositório de bicicletas (BR-INV-04 e filtros da listagem), na base embebida (H2): são consultas
 * derivadas e portáveis, por isso não precisam do PostgreSQL. A unicidade e os bloqueios, que dependem do motor
 * de produção, estão em {@code HubRepositoryIT} e {@code FleetConcurrencyIT}.
 *
 * <p>Os dados "dado que" são escritos com o {@link TestEntityManager}, e não com o repositório que está a ser
 * testado. Cada teste é revertido no fim.
 */
@DataJpaTest
class BicycleRepositoryTest {

	private static final BigDecimal LAT = new BigDecimal("40.6");
	private static final BigDecimal LON = new BigDecimal("-8.6");

	@Autowired
	TestEntityManager entityManager;

	@Autowired
	BicycleRepository bicycles;

	private Hub forum;
	private Hub estacao;

	/**
	 * Forum: duas bicicletas disponíveis e uma reservada (todas ocupam lugar). Estação: uma disponível.
	 * Fora de qualquer hub: uma em manutenção e uma em uso.
	 */
	@BeforeEach
	void givenAFleet() {
		forum = entityManager.persist(new Hub("hub-forum", "Forum Aveiro", LAT, LON, 5));
		estacao = entityManager.persist(new Hub("hub-estacao", "Estação", LAT, LON, 5));
		bicycleIn("bike-1", forum, BicycleStatus.DISPONIVEL);
		bicycleIn("bike-2", forum, BicycleStatus.DISPONIVEL);
		bicycleIn("bike-3", forum, BicycleStatus.RESERVADA);
		bicycleIn("bike-4", estacao, BicycleStatus.DISPONIVEL);
		bicycleIn("bike-5", null, BicycleStatus.MANUTENCAO);
		bicycleIn("bike-6", null, BicycleStatus.EM_USO);
		entityManager.flush();
		entityManager.clear();
	}

	@Test
	void occupiedSlotsCountEveryBicycleWhoseCurrentHubIsThatHub() {
		assertThat(bicycles.countByCurrentHub(forum)).isEqualTo(3); // a reservada continua a ocupar o lugar
	}

	@Test
	void bicyclesOfOtherHubsOrOutsideAnyHubDoNotTakeASlot() {
		assertThat(bicycles.countByCurrentHub(estacao)).isEqualTo(1);
	}

	@Test
	void filtersByStatus() {
		assertThat(bicycles.findByStatus(BicycleStatus.DISPONIVEL)).extracting(Bicycle::getFleetId)
				.containsExactlyInAnyOrder("bike-1", "bike-2", "bike-4");
	}

	@Test
	void filtersByCurrentHub() {
		assertThat(bicycles.findByCurrentHubIdentifier("hub-forum")).extracting(Bicycle::getFleetId)
				.containsExactlyInAnyOrder("bike-1", "bike-2", "bike-3");
	}

	@Test
	void filtersByStatusAndCurrentHub() {
		assertThat(bicycles.findByStatusAndCurrentHubIdentifier(BicycleStatus.DISPONIVEL, "hub-forum"))
				.extracting(Bicycle::getFleetId)
				.containsExactlyInAnyOrder("bike-1", "bike-2");
	}

	@Test
	void findsABicycleByItsFleetIdOrNothing() {
		assertThat(bicycles.findByFleetId("bike-5")).get().extracting(Bicycle::getStatus)
				.isEqualTo(BicycleStatus.MANUTENCAO);
		assertThat(bicycles.findByFleetId("bike-99")).isEmpty();
	}

	private void bicycleIn(String fleetId, Hub hub, BicycleStatus status) {
		Bicycle bicycle = new Bicycle(fleetId, hub);
		bicycle.setStatus(status);
		entityManager.persist(bicycle);
	}
}
