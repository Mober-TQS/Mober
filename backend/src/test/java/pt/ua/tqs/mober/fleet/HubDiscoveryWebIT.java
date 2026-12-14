package pt.ua.tqs.mober.fleet;

import org.junit.jupiter.api.Test;

import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.options.AriaRole;

import pt.ua.tqs.mober.support.web.Accessibility;
import pt.ua.tqs.mober.support.web.MapPage;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;

class HubDiscoveryWebIT extends CourierMapSupport {
	@Test
	void courierCanRestoreDistantHubsAfterUsingLocation() {
		Hub near = hub("Central", 40.64);
		Hub far = hub("Norte", 40.74);
		bike(near, 85);
		bike(far, 95);
		locateAt(40.63, -8.65);
		MapPage map = openMap();
		assertThat(map.stations()).containsText(far.getName());

		page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Usar localização")).click();
		assertThat(page.locator("#radius-status")).hasText("Postos até 5 km em linha reta.");
		assertThat(map.stations()).containsText(near.getName());
		assertThat(map.stations()).not().containsText(far.getName());

		page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Ver todos os postos")).click();
		assertThat(map.stations()).containsText(far.getName());
		assertThat(map.stations()).containsText(near.getName());
	}

	@Test
	void courierCanReserveOnlyBikesAtOrAboveMinimumBattery() {
		Hub hub = hub("Central", 40.64);
		String low = bike(hub, 74);
		String minimum = bike(hub, 75);
		String high = bike(hub, 90);

		openMap().selectHub(hub.getName());

		Locator details = page.locator("#details");
		assertThat(details).containsText("2 bicicletas disponíveis");
		assertThat(details.getByRole(AriaRole.LISTITEM)).hasCount(2);
		assertThat(details).not().containsText(low);
		assertThat(details.getByLabel("Reservar bicicleta " + low)).hasCount(0);
		assertThat(details).containsText(minimum + " · 75% de bateria");
		assertThat(details.getByLabel("Reservar bicicleta " + minimum)).isEnabled();
		assertThat(details).containsText(high + " · 90% de bateria");
		assertThat(details.getByLabel("Reservar bicicleta " + high)).isEnabled();
		Accessibility.check(page);
	}
}
