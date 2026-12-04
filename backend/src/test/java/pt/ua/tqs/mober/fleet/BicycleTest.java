package pt.ua.tqs.mober.fleet;

import java.math.BigDecimal;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * BR-INV-03 e BR-INV-08: estado inicial e elegibilidade. O mínimo de bateria vem da configuração
 * ({@link FleetProperties}, 75 % por omissão); aqui usa-se o valor da regra de negócio.
 */
class BicycleTest {

	private static final BigDecimal MIN_BATTERY = new BigDecimal("75");

	private Hub hub;
	private Bicycle bicycle;

	@BeforeEach
	void setUp() {
		hub = new Hub("hub-forum", "Forum Aveiro", new BigDecimal("40.6412"), new BigDecimal("-8.6501"), 5);
		bicycle = new Bicycle("mober-bike-0001", hub);
	}

	@Test
	void newBicycleIsAvailableInItsHubWithUnknownBattery() {
		assertThat(bicycle.getStatus()).isEqualTo(BicycleStatus.DISPONIVEL);
		assertThat(bicycle.getCurrentHub()).isSameAs(hub);
		assertThat(bicycle.getBatteryPercent()).isNull();
		assertThat(bicycle.isFaultBlocked()).isFalse();
	}

	@Test
	void unknownBatteryIsNotEligible() {
		assertThat(bicycle.isEligibleForBooking(MIN_BATTERY)).isFalse();
	}

	@ParameterizedTest(name = "bateria {0} % elegível com mínimo de 75 %: {1}")
	@CsvSource({ "0, false", "74, false", "74.99, false", "75, true", "75.01, true", "100, true" })
	void eligibilityRequiresAtLeastTheMinimumBattery(String battery, boolean expected) {
		bicycle.setBatteryPercent(new BigDecimal(battery));

		assertThat(bicycle.isEligibleForBooking(MIN_BATTERY)).isEqualTo(expected);
	}

	@ParameterizedTest
	@EnumSource(value = BicycleStatus.class, names = "DISPONIVEL", mode = EnumSource.Mode.EXCLUDE)
	void onlyAvailableBicyclesAreEligible(BicycleStatus status) {
		bicycle.setBatteryPercent(new BigDecimal("100"));
		bicycle.setStatus(status);

		assertThat(bicycle.isEligibleForBooking(MIN_BATTERY)).isFalse();
	}

	@Test
	void bicycleOutsideAHubIsNotEligible() {
		bicycle.setBatteryPercent(new BigDecimal("100"));
		bicycle.setCurrentHub(null);

		assertThat(bicycle.isEligibleForBooking(MIN_BATTERY)).isFalse();
	}

	@Test
	void bicycleInAnInactiveHubIsNotEligible() {
		bicycle.setBatteryPercent(new BigDecimal("100"));
		hub.deactivate();

		assertThat(bicycle.isEligibleForBooking(MIN_BATTERY)).isFalse();
	}

	@Test
	void bicycleBlockedByAFaultIsNotEligible() {
		bicycle.setBatteryPercent(new BigDecimal("100"));
		bicycle.setFaultBlocked(true);

		assertThat(bicycle.isEligibleForBooking(MIN_BATTERY)).isFalse();
	}
}
