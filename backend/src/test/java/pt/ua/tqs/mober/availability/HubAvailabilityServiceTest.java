package pt.ua.tqs.mober.availability;

import java.math.BigDecimal;
import java.util.List;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static pt.ua.tqs.mober.availability.HubAvailabilityService.*;

class HubAvailabilityServiceTest {
	@Test
	void groupsOnlyEligibleBikesAndKeepsEmptyActiveHubs() {
		var hubs = List.of(new Hub(1, "Central", BigDecimal.ONE, BigDecimal.TEN, true),
				new Hub(2, "Vazio", BigDecimal.ZERO, BigDecimal.ZERO, true),
				new Hub(3, "Inativo", BigDecimal.ZERO, BigDecimal.ZERO, false));
		var bikes = List.of(new Bike(10, 1L, "DISPONIVEL", false, new BigDecimal("75")),
				new Bike(11, 1L, "DISPONIVEL", false, new BigDecimal("74")),
				new Bike(12, 1L, "RESERVADA", false, new BigDecimal("100")),
				new Bike(13, 1L, "DISPONIVEL", true, new BigDecimal("100")),
				new Bike(14, 1L, "DISPONIVEL", false, null),
				new Bike(15, null, "DISPONIVEL", false, new BigDecimal("100")),
				new Bike(16, 3L, "DISPONIVEL", false, new BigDecimal("100")));
		Source source = new Source() {
			public List<Hub> findHubs() { return hubs; }
			public List<Bike> findBikes() { return bikes; }
		};

		var result = new HubAvailabilityService(source, new BigDecimal("75")).findAvailability();
		assertThat(result).hasSize(2);
		assertThat(result.get(0).name()).isEqualTo("Central");
		assertThat(result.get(0).latitude()).isEqualByComparingTo("1");
		assertThat(result.get(0).availableCount()).isEqualTo(1);
		assertThat(result.get(0).bikes()).containsExactly(new AvailableBike(10, new BigDecimal("75")));
		assertThat(result.get(1).availableCount()).isZero();
	}

	@Test
	void rejectsInvalidConfigurationEvenWithoutBikes() {
		Source empty = new Source() {
			public List<Hub> findHubs() { return List.of(); }
			public List<Bike> findBikes() { return List.of(); }
		};
		assertThatThrownBy(() -> new HubAvailabilityService(empty, new BigDecimal("101")))
				.isInstanceOf(IllegalArgumentException.class);
	}
}
