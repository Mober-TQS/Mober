package pt.ua.tqs.mober.fleet;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;

import pt.ua.tqs.mober.TestDatabaseConfig;
import pt.ua.tqs.mober.user.Role;
import pt.ua.tqs.mober.user.User;
import pt.ua.tqs.mober.user.UserRepository;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** BR-EST08-03: mesmo que o código falhe, o PostgreSQL não deixa gravar duas utilizações ativas. */
@SpringBootTest
@Import(TestDatabaseConfig.class)
class UsageConstraintsIT {

	private static final Instant NOW = Instant.parse("2026-12-10T10:00:00Z");
	private static final Duration MAX_DURATION = Duration.ofHours(10);

	@Autowired
	UsageRepository usages;

	@Autowired
	UsagePeriodRepository periods;

	@Autowired
	BicycleRepository bicycles;

	@Autowired
	HubRepository hubs;

	@Autowired
	UserRepository users;

	private User courier;
	private User other;
	private Hub hub;
	private Bicycle bicycle;
	private Usage usage;
	private UsagePeriod period;

	@BeforeEach
	void aCourierWithABicycle() {
		clean();
		courier = users.save(new User("Estafeta", "constraint-1@example.org", "hash", Role.COURIER));
		other = users.save(new User("Outro", "constraint-2@example.org", "hash", Role.COURIER));
		hub = hubs.save(new Hub("hub-usage", "Utilizações", new BigDecimal("40.6"), new BigDecimal("-8.6"), 3));
		bicycle = bicycles.save(new Bicycle("bike-usage-1", hub));
		usage = usages.save(new Usage(courier, NOW, MAX_DURATION));
		period = periods.save(new UsagePeriod(usage, bicycle, null, hub, NOW));
	}

	@AfterEach
	void clean() {
		periods.deleteAll();
		usages.deleteAll();
		bicycles.deleteAll();
		hubs.deleteAll();
		users.deleteAll();
	}

	@Test
	void aCourierHasOnlyOneActiveUsage() {
		assertThatThrownBy(() -> usages.saveAndFlush(new Usage(courier, NOW, MAX_DURATION)))
				.isInstanceOf(DataIntegrityViolationException.class);
	}

	@Test
	void aBicycleIsInOnlyOneOpenPeriod() {
		Usage others = usages.save(new Usage(other, NOW, MAX_DURATION));

		assertThatThrownBy(() -> periods.saveAndFlush(new UsagePeriod(others, bicycle, null, hub, NOW)))
				.isInstanceOf(DataIntegrityViolationException.class);
	}

	@Test
	void aUsageHasOnlyOneOpenPeriod() {
		Bicycle second = bicycles.save(new Bicycle("bike-usage-2", hub));

		assertThatThrownBy(() -> periods.saveAndFlush(new UsagePeriod(usage, second, null, hub, NOW)))
				.isInstanceOf(DataIntegrityViolationException.class);
	}

	@Test
	void afterEndingTheCourierAndTheBicycleCanStartAgain() {
		period.end(NOW.plusSeconds(60));
		periods.saveAndFlush(period);
		usage.end(NOW.plusSeconds(60));
		usages.saveAndFlush(usage);

		assertThatCode(() -> {
			Usage next = usages.saveAndFlush(new Usage(courier, NOW.plusSeconds(120), MAX_DURATION));
			periods.saveAndFlush(new UsagePeriod(next, bicycle, null, hub, NOW.plusSeconds(120)));
		}).doesNotThrowAnyException();
	}
}
