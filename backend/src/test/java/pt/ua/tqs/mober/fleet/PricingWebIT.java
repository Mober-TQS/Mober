package pt.ua.tqs.mober.fleet;

import java.util.UUID;
import java.util.regex.Pattern;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.microsoft.playwright.Page;
import com.microsoft.playwright.Request;
import com.microsoft.playwright.options.AriaRole;

import pt.ua.tqs.mober.support.web.Accessibility;
import pt.ua.tqs.mober.support.web.LoginPage;
import pt.ua.tqs.mober.support.web.MapPage;
import pt.ua.tqs.mober.user.Role;
import pt.ua.tqs.mober.user.User;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;
import static org.assertj.core.api.Assertions.assertThat;

/** Tarifas configuráveis (US-ADM-04): o que o administrador guarda é o que o estafeta vê e aceita. */
class PricingWebIT extends CourierMapSupport {
	private User administrator;

	@BeforeEach
	void startFromTheInitialValues() {
		jdbc.update("delete from pricing_change");
	}

	@AfterEach
	void restoreTheInitialValues() {
		jdbc.update("delete from pricing_change");
		if (administrator != null) users.delete(administrator);
	}

	@Test
	void courierSeesAndReservesWithTheValuesSetByTheAdministrator() {
		Hub station = hub("Central", 40.64);
		String chosen = bike(station, 90);
		MapPage map = openMap();
		map.selectHub(station.getName());
		assertThat(page.locator("#details")).containsText("caução temporária de 10,00 € e 0,070 €/km");

		changeTariffs("12,50", "0,095");

		page.reload();
		map.selectHub(station.getName());
		assertThat(page.locator("#details")).containsText("caução temporária de 12,50 € e 0,095 €/km");
		Request reservation = page.waitForRequest(
				request -> request.method().equals("POST") && request.url().endsWith("/api/reservations"),
				() -> map.reserveButton(chosen).click());

		// O servidor aceita um pedido sem valores: é preciso confirmar o que o mapa enviou
		assertThat(reservation.postData()).contains("\"expectedPricePerKm\":0.095,\"expectedDepositAmount\":12.5}");
		assertThat(map.reservation()).containsText("Reserva confirmada.");
		assertThat(map.reservation()).containsText("Caução: 12,50 €");
		assertThat(map.reservation()).containsText("Preço: 0,095 €/km.");
	}

	/** O administrador, noutra sessão, altera as tarifas na página. */
	private void changeTariffs(String deposit, String price) {
		String password = "password-de-teste";
		administrator = users.save(new User("Administrador", UUID.randomUUID() + "@mober.test",
				encoder.encode(password), Role.ADMIN));
		Page admin = newSession();
		new LoginPage(admin).login(administrator.getEmail(), password);
		admin.waitForURL(Pattern.compile(".*/admin-users\\.html"));
		admin.getByRole(AriaRole.LINK, new Page.GetByRoleOptions().setName("Tarifas")).click();
		assertThat(admin.locator("#current-deposit")).hasText("10,00 €");

		admin.getByLabel("Caução (€)").fill(deposit);
		admin.getByLabel("Preço por quilómetro (€/km)").fill(price);
		admin.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Guardar tarifas")).click();

		assertThat(admin.locator("#pricing-msg")).hasText("Tarifas guardadas.");
		assertThat(admin.locator("#current-deposit")).hasText(deposit + " €");
		assertThat(admin.locator("#current-price")).hasText(price + " €/km");
		Accessibility.check(admin);
	}
}
