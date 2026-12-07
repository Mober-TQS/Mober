package pt.ua.tqs.mober.fleet;

import java.math.BigDecimal;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import jakarta.persistence.EntityManager;
import pt.ua.tqs.mober.TestDatabaseConfig;
import pt.ua.tqs.mober.availability.HubAvailabilityService;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doAnswer;

/** Altera hub e bicicleta entre as duas leituras, numa transação independente. */
@SpringBootTest
@Import(TestDatabaseConfig.class)
class AvailabilitySnapshotIT {

	@Autowired HubRepository hubs;
	@Autowired PersistentAvailabilitySource source;
	@Autowired JdbcTemplate jdbc;
	@Autowired EntityManager entityManager;
	@Autowired PlatformTransactionManager transactions;
	@MockitoSpyBean BicycleRepository bikes;

	@Test
	void concurrentChangesCannotProduceAnImpossibleAvailability() {
		Hub hub = hubs.saveAndFlush(AvailabilityFixtures.hub("Snapshot", BigDecimal.ZERO, BigDecimal.ZERO, 3, false));
		Bicycle bike = bikes.saveAndFlush(AvailabilityFixtures.bike("SNAPSHOT-1", hub, BicycleStatus.DISPONIVEL,
				new BigDecimal("90"), false));
		AtomicBoolean updated = new AtomicBoolean();
		TransactionTemplate write = new TransactionTemplate(transactions);
		write.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);

		try {
			doAnswer(invocation -> {
				var original = entityManager.createQuery(
						"select b from Bicycle b left join fetch b.currentHub", Bicycle.class).getResultList();
				entityManager.clear(); // A segunda leitura tem de ir à base de dados, sem usar a cache do JPA.
				if (updated.compareAndSet(false, true)) {
					write.executeWithoutResult(status -> {
						jdbc.update("update hub set active = true where id = ?", hub.getId());
						jdbc.update("update bicycle set status = 'RESERVADA' where id = ?", bike.getId());
					});
				}
				return original;
			}).when(bikes).findAll();

			var service = new HubAvailabilityService(source);
			TransactionTemplate caller = new TransactionTemplate(transactions);
			caller.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
			caller.executeWithoutResult(status -> assertThat(service.findAvailability()).isEmpty());
			assertThat(updated).isTrue();
			var afterUpdate = service.findAvailability();
			assertThat(afterUpdate).hasSize(1);
			assertThat(afterUpdate.get(0).availableCount()).isZero();
		} finally {
			bikes.deleteById(bike.getId());
			hubs.deleteById(hub.getId());
		}
	}
}
