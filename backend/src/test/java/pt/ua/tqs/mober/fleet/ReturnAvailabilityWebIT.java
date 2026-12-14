package pt.ua.tqs.mober.fleet;

import org.junit.jupiter.api.Test;

import pt.ua.tqs.mober.support.web.MapPage;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;

class ReturnAvailabilityWebIT extends CourierMapSupport {
	@Test
	void returnModeShowsOnlyActiveHubsWithFreeSlotsAndCountsReservedBikesAsParked() {
		Hub empty = hub("Vazio", 40.63, 2);
		Hub partial = hub("Central", 40.64, 2);
		Hub full = hub("Cheio", 40.65, 1);
		Hub inactive = hub("Inativo", 40.66, 2);
		String reserved = bike(partial, 90);
		bike(full, 95);
		bike(inactive, 95);
		inactive.deactivate();
		hubs.save(inactive);

		MapPage map = openMap();
		assertThat(map.stations()).containsText(full.getName());
		map.selectHub(partial.getName());
		map.reserveButton(reserved).click();
		assertThat(map.reservation()).containsText("Reserva confirmada.");
		// Recarregar para verificar as vagas calculadas pelo servidor após a reserva.
		page.reload();
		assertThat(map.reservation()).containsText(reserved);
		assertThat(map.stations()).containsText(full.getName());

		map.findReturnSlots();

		map.selectHub(empty.getName());
		assertThat(page.locator("#details")).containsText("2 vagas disponíveis");
		map.selectHub(partial.getName());
		assertThat(page.locator("#details")).containsText("1 vaga disponível");
		assertThat(map.stations()).not().containsText(full.getName());
		assertThat(map.stations()).not().containsText(inactive.getName());
	}

	@Test
	void courierCanReturnToBikeSearchWhenAllHubsAreFull() {
		Hub full = hub("Central", 40.63, 1);
		String available = bike(full, 95);
		MapPage map = openMap();
		assertThat(map.stations()).containsText(full.getName());

		map.findReturnSlots();
		assertThat(map.stations()).hasText("Não há postos com vagas para devolução.");

		map.findBikes();
		map.selectHub(full.getName());
		assertThat(map.reserveButton(available)).isEnabled();
	}
}
