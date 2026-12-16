package pt.ua.tqs.mober.fleet;


import java.math.BigDecimal;
import java.time.Clock;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import pt.ua.tqs.mober.availability.HubAvailabilityService;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AvailabilityConsistencyTest {
	@Test
	void availabilityAndFleetListingUseTheSameConfiguredEligibility() {
		HubRepository hubs = mock(HubRepository.class);
		BicycleRepository bicycles = mock(BicycleRepository.class);
		FleetProperties properties = new FleetProperties(new BigDecimal("80"));
		Hub hub = new Hub("central", "Central", BigDecimal.ZERO, BigDecimal.ZERO, 10);
		ReflectionTestUtils.setField(hub, "id", 1L);
		Bicycle eligible = AvailabilityFixtures.bike("eligible", hub, BicycleStatus.DISPONIVEL, new BigDecimal("80"), false);
		Bicycle low = AvailabilityFixtures.bike("low", hub, BicycleStatus.DISPONIVEL, new BigDecimal("79.99"), false);
		Bicycle blocked = AvailabilityFixtures.bike("blocked", hub, BicycleStatus.DISPONIVEL, new BigDecimal("100"), true);
		Bicycle unknown = AvailabilityFixtures.bike("unknown", hub, BicycleStatus.DISPONIVEL, null, false);
		Bicycle reserved = AvailabilityFixtures.bike("reserved", hub, BicycleStatus.RESERVADA, new BigDecimal("100"), false);
		List<Bicycle> all = List.of(eligible, low, blocked, unknown, reserved);
		for (int i = 0; i < all.size(); i++) ReflectionTestUtils.setField(all.get(i), "id", (long) i + 1);
		when(hubs.findAll()).thenReturn(List.of(hub));
		when(bicycles.findAll()).thenReturn(all);

		var fleet = new FleetService(hubs, bicycles, properties, Clock.systemUTC(), event -> {}).listBicycles(null, null);
		var source = new PersistentAvailabilitySource(hubs, bicycles, properties);
		var available = new HubAvailabilityService(source).findAvailability().get(0).bikes();
		assertThat(fleet).filteredOn(FleetService.BicycleView::eligibleForBooking)
				.extracting(FleetService.BicycleView::fleetId).containsExactly("eligible");
		assertThat(available).extracting(HubAvailabilityService.AvailableBike::fleetId).containsExactly(eligible.getFleetId());
	}
}
