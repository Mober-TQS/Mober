package pt.ua.tqs.mober.fleet;

import java.math.BigDecimal;
import java.util.UUID;
import java.util.regex.Pattern;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.crypto.password.PasswordEncoder;

import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.options.AriaRole;

import pt.ua.tqs.mober.TestDatabaseConfig;
import pt.ua.tqs.mober.support.web.Accessibility;
import pt.ua.tqs.mober.support.web.BrowserSupport;
import pt.ua.tqs.mober.support.web.LoginPage;
import pt.ua.tqs.mober.user.Role;
import pt.ua.tqs.mober.user.User;
import pt.ua.tqs.mober.user.UserRepository;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * A página da frota no browser (SCRUM-352): os fluxos principais, confirmados no ecrã e na base de dados. As regras e
 * os limites são testados mais abaixo ({@code FleetServiceTest}, {@code FleetControllersTest}, {@code fleet.test.js}).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestDatabaseConfig.class)
class FleetWebIT extends BrowserSupport {

	@Autowired
	BicycleRepository bicycles;

	@Autowired
	HubRepository hubs;

	@Autowired
	UserRepository users;

	@Autowired
	PasswordEncoder encoder;

	private final String unique = UUID.randomUUID().toString().substring(0, 8);
	private User account;

	@AfterEach
	void cleanUp() {
		// Só os dados deste teste: a base de dados é partilhada com as outras classes
		bicycles.deleteAll(bicycles.findAll().stream().filter(bike -> bike.getFleetId().endsWith(unique)).toList());
		hubs.deleteAll(hubs.findAll().stream().filter(hub -> hub.getIdentifier().endsWith(unique)).toList());
		if (account != null) users.delete(account);
	}

	@Test
	void theAdministratorRegistersAHubAndABicycleInIt() {
		openFleetAs(Role.ADMIN);
		Locator hubForm = form("Registar hub");
		hubForm.getByLabel("Identificador").fill("hub-" + unique);
		hubForm.getByLabel("Nome").fill("Fórum " + unique);
		hubForm.getByLabel("Latitude").fill("40.6412");
		hubForm.getByLabel("Longitude").fill("-8.6501");
		hubForm.getByLabel("Capacidade").fill("3");
		press("Registar hub");

		assertThat(hubRow("Fórum " + unique)).containsText("0 / 3");
		Hub hub = hubs.findByIdentifier("hub-" + unique).orElseThrow();
		assertThat(hub.getName()).isEqualTo("Fórum " + unique);
		assertThat(hub.getLatitude()).isEqualByComparingTo("40.6412");
		assertThat(hub.getLongitude()).isEqualByComparingTo("-8.6501");
		assertThat(hub.getCapacity()).isEqualTo(3);

		Locator bikeForm = form("Registar bicicleta");
		bikeForm.getByLabel("Identificador").fill("bike-" + unique);
		bikeForm.getByLabel("Hub").selectOption("hub-" + unique);
		press("Registar bicicleta");

		assertThat(bikeRow()).containsText("Disponível");
		assertThat(bikeRow()).containsText("Fórum " + unique);
		assertThat(hubRow("Fórum " + unique)).containsText("1 / 3");
		assertBicycleIs(BicycleStatus.DISPONIVEL, "hub-" + unique);
		Accessibility.check(page);
	}

	@Test
	void theAdministratorDeactivatesActivatesAndRetiresABicycle() {
		Hub origin = hub("Origem", 2);
		Hub destination = hub("Destino", 2);
		bicycles.save(new Bicycle("bike-" + unique, origin));
		openFleetAs(Role.ADMIN);

		manageBicycle();
		press("Desativar");
		assertThat(bikeRow()).containsText("Em manutenção");
		assertThat(bikeRow()).containsText("Fora de um hub");
		assertBicycleIs(BicycleStatus.MANUTENCAO, null);

		manageBicycle();
		page.getByLabel("Hub onde fica").selectOption(destination.getIdentifier());
		press("Ativar");
		assertThat(bikeRow()).containsText("Disponível");
		assertThat(bikeRow()).containsText(destination.getName());
		assertBicycleIs(BicycleStatus.DISPONIVEL, destination.getIdentifier());

		manageBicycle();
		press("Retirar");
		press("Confirmar retirada");
		assertThat(bikeRow()).containsText("Retirada");
		assertThat(bikeRow().getByRole(AriaRole.BUTTON)).hasCount(0);
		assertBicycleIs(BicycleStatus.RETIRADA, null);
	}

	@Test
	void theOperatorRecordsTheBatteryAndMovesABicycle() {
		Hub origin = hub("Origem", 2);
		Hub destination = hub("Destino", 2);
		bicycles.save(new Bicycle("bike-" + unique, origin));
		openFleetAs(Role.OPERATOR);
		assertThat(bikeRow()).containsText("Desconhecida");

		manageBicycle();
		Accessibility.check(page);
		page.getByLabel("Bateria (%)").fill("80");
		press("Registar bateria");
		assertThat(bikeRow()).containsText("80 %");
		assertThat(bikeRow()).containsText("Sim"); // já pode ser reservada
		assertThat(bicycles.findByFleetId("bike-" + unique).orElseThrow().getBatteryPercent())
				.isEqualByComparingTo("80");

		manageBicycle();
		page.getByLabel("Hub de destino").selectOption(destination.getIdentifier());
		press("Mover");
		assertThat(bikeRow()).containsText(destination.getName());
		assertThat(hubRow(origin.getName())).containsText("0 / 2");
		assertThat(hubRow(destination.getName())).containsText("1 / 2");
		assertBicycleIs(BicycleStatus.DISPONIVEL, destination.getIdentifier());
	}

	/** Outra pessoa ocupa a última vaga depois de a página abrir: a recusa do servidor chega ao operador. */
	@Test
	void movingToAHubThatMeanwhileFilledUpIsExplainedAndChangesNothing() {
		Hub origin = hub("Origem", 2);
		Hub destination = hub("Destino", 1);
		bicycles.save(new Bicycle("bike-" + unique, origin));
		openFleetAs(Role.OPERATOR);
		manageBicycle();
		page.getByLabel("Hub de destino").selectOption(destination.getIdentifier());

		bicycles.save(new Bicycle("outra-" + unique, destination));
		press("Mover");

		assertThat(page.locator("#manage-msg")).hasText("O hub não tem vagas livres");
		assertThat(hubRow(destination.getName())).containsText("1 / 1");
		assertThat(page.getByLabel("Hub de destino")).hasValue("");
		assertBicycleIs(BicycleStatus.DISPONIVEL, origin.getIdentifier());
	}

	@Test
	void theCourierCannotOpenThePage() {
		account = account(Role.COURIER);
		new LoginPage(page).login(account.getEmail(), unique);
		page.waitForURL(Pattern.compile(".*/map\\.html"));

		page.navigate("/fleet.html");

		assertThat(page).hasURL(Pattern.compile(".*/profile\\.html"));
	}

	// ---- utilitários ----

	private User account(Role role) {
		return users.save(new User("Conta " + unique, unique + "@mober.test", encoder.encode(unique), role));
	}

	private Hub hub(String name, int capacity) {
		return hubs.save(new Hub(name.toLowerCase() + "-" + unique, name + " " + unique, new BigDecimal("40.6"),
				new BigDecimal("-8.6"), capacity));
	}

	private void manageBicycle() {
		press("Gerir bicicleta bike-" + unique);
	}

	/** Entra com uma conta do perfil dado e abre a frota pelo menu, como um utilizador. */
	private void openFleetAs(Role role) {
		account = account(role);
		new LoginPage(page).login(account.getEmail(), unique);
		page.waitForURL(Pattern.compile(".*/(admin-users|operator-tickets)\\.html"));
		page.getByRole(AriaRole.LINK, new Page.GetByRoleOptions().setName("Frota").setExact(true)).click();
		assertThat(page.getByRole(AriaRole.HEADING, new Page.GetByRoleOptions().setName("Frota").setExact(true)))
				.isVisible();
	}

	private Locator form(String name) {
		return page.getByRole(AriaRole.FORM, new Page.GetByRoleOptions().setName(name).setExact(true));
	}

	private void press(String button) {
		page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName(button).setExact(true)).click();
	}

	private Locator bikeRow() {
		return page.locator("#bikes-body tr").filter(new Locator.FilterOptions().setHasText("bike-" + unique));
	}

	private Locator hubRow(String name) {
		return page.locator("#hubs-body tr").filter(new Locator.FilterOptions().setHasText(name));
	}

	/** O que ficou gravado; o hub é {@code null} se a bicicleta tiver de estar fora de um hub. */
	private void assertBicycleIs(BicycleStatus status, String hubIdentifier) {
		Bicycle stored = bicycles.findByFleetId("bike-" + unique).orElseThrow();
		assertThat(stored.getStatus()).isEqualTo(status);
		Long hubId = hubIdentifier == null ? null : hubs.findByIdentifier(hubIdentifier).orElseThrow().getId();
		assertThat(stored.getCurrentHub() == null ? null : stored.getCurrentHub().getId()).isEqualTo(hubId);
	}
}
