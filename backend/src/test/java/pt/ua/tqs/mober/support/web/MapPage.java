package pt.ua.tqs.mober.support.web;

import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.options.AriaRole;

public record MapPage(Page page) {
	public Locator stations() {
		return page.locator("#stations");
	}

	public void selectHub(String name) {
		stations().getByRole(AriaRole.BUTTON)
				.filter(new Locator.FilterOptions().setHas(page.getByText(name, new Page.GetByTextOptions().setExact(true))))
				.click();
	}

	public void findReturnSlots() {
		page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Encontrar vagas para devolução")).click();
	}

	public void findBikes() {
		page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Procurar bicicletas")).click();
	}

	public Locator reservation() {
		return page.locator("#reservation-status");
	}

	public Locator reserveButton(String fleetId) {
		return page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions()
				.setName("Reservar bicicleta " + fleetId).setExact(true));
	}

	public void pickUp(String fleetId) {
		page.getByLabel("Levantar bicicleta " + fleetId, new Page.GetByLabelOptions().setExact(true)).click();
	}
}
