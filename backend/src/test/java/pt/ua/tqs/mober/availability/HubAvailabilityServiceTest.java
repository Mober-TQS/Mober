package pt.ua.tqs.mober.availability;

import java.math.BigDecimal;
import java.util.List;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static pt.ua.tqs.mober.availability.HubAvailabilityService.*;

class HubAvailabilityServiceTest {
	@Test
	void groupsOnlyEligibleBikesAndKeepsEmptyActiveHubs() {
		var hubs = List.of(new Hub("hub-1", "Central", BigDecimal.ONE, BigDecimal.TEN, true, 6),
				new Hub("hub-2", "Vazio", BigDecimal.ZERO, BigDecimal.ZERO, true, 2),
				new Hub("hub-3", "Inativo", BigDecimal.ZERO, BigDecimal.ZERO, false, 1));
		var bikes = List.of(new Bike("bike-10", "hub-1", true, new BigDecimal("75")),
				new Bike("bike-11", "hub-1", false, new BigDecimal("74")),
				new Bike("bike-12", "hub-1", false, new BigDecimal("100")),
				new Bike("bike-13", "hub-1", false, new BigDecimal("100")),
				new Bike("bike-14", "hub-1", false, null),
				new Bike("bike-15", null, false, new BigDecimal("100")),
				new Bike("bike-16", "hub-3", false, new BigDecimal("100")));
		Source source = new Source() {
			public List<Hub> findHubs() { return hubs; }
			public List<Bike> findBikes() { return bikes; }
		};

		var result = new HubAvailabilityService(source).findAvailability();
		assertThat(result).hasSize(2);
		assertThat(result.get(0).name()).isEqualTo("Central");
		assertThat(result.get(0).latitude()).isEqualByComparingTo("1");
		assertThat(result.get(0).availableCount()).isEqualTo(1);
		assertThat(result.get(0).freeSlots()).isEqualTo(1);
		assertThat(result.get(0).bikes()).containsExactly(new AvailableBike("bike-10", new BigDecimal("75")));
		assertThat(result.get(1).availableCount()).isZero();
		assertThat(result.get(1).freeSlots()).isEqualTo(2);
	}

}
