package pt.ua.tqs.mober.user;

import java.util.UUID;
import java.util.regex.Pattern;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.security.crypto.password.PasswordEncoder;

import com.microsoft.playwright.Browser;
import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.BrowserType;
import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Playwright;
import com.microsoft.playwright.Route;
import com.microsoft.playwright.assertions.PlaywrightAssertions;
import com.microsoft.playwright.options.AriaRole;

import pt.ua.tqs.mober.TestDatabaseConfig;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Testes de aceitação no browser: a aplicação real, a base de dados real e o browser (Playwright).
 * Os dados são preparados diretamente no repositório e o resto acontece pela interface.
 * Cada teste usa emails próprios e um browser context novo, por isso não dependem da ordem.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestDatabaseConfig.class)
class AccountWebIT {

	private static final String PASSWORD = "password-de-teste";

	@LocalServerPort
	int port;

	@Autowired
	UserRepository users;

	@Autowired
	PasswordEncoder passwordEncoder;

	private static Playwright playwright;
	private static Browser browser;
	private BrowserContext context;
	private String baseUrl;

	@BeforeAll
	static void startBrowser() {
		playwright = Playwright.create();
		browser = playwright.chromium().launch(new BrowserType.LaunchOptions().setHeadless(true));
	}

	@AfterAll
	static void stopBrowser() {
		browser.close();
		playwright.close();
	}

	@BeforeEach
	void newContext() {
		context = browser.newContext();
		// O mapa usa Leaflet e OpenStreetMap: os testes não dependem da internet
		context.route(url -> !url.startsWith("http://localhost"), Route::abort);
		baseUrl = "http://localhost:" + port;
	}

	@AfterEach
	void closeContext() {
		context.close();
	}

	@Test
	void courierSeesTheirOwnProfileAfterLoggingIn() {
		User courier = arrange("Rita Costa", Role.COURIER, false);
		Page page = context.newPage();

		login(page, courier.getEmail(), PASSWORD);

		PlaywrightAssertions.assertThat(page).hasURL(Pattern.compile(".*/map\\.html"));
		page.getByRole(AriaRole.LINK, new Page.GetByRoleOptions().setName("A minha conta")).click();

		PlaywrightAssertions.assertThat(page).hasURL(Pattern.compile(".*/profile\\.html"));
		PlaywrightAssertions.assertThat(page.locator("#profile")).containsText("Rita Costa");
		PlaywrightAssertions.assertThat(page.locator("#profile")).containsText("Estafeta");
	}

	@Test
	void courierSessionIsSharedWithTheMapAndSurvivesAReload() {
		User courier = arrange("Vera Pinto", Role.COURIER, false);
		Page page = context.newPage();
		login(page, courier.getEmail(), PASSWORD);
		PlaywrightAssertions.assertThat(page).hasURL(Pattern.compile(".*/map\\.html"));

		page.reload();

		PlaywrightAssertions.assertThat(page.locator("#topbar")).containsText("Vera Pinto");
		PlaywrightAssertions.assertThat(page.locator("#notice"))
				.hasText(Pattern.compile("Disponibilidade obtida|Não foram encontrados postos"));
	}

	@Test
	void operatorGoesToTheirProfileAfterLoggingIn() {
		User operator = arrange("Carlos Mendes", Role.OPERATOR, false);
		Page page = context.newPage();

		login(page, operator.getEmail(), PASSWORD);

		PlaywrightAssertions.assertThat(page).hasURL(Pattern.compile(".*/profile\\.html"));
	}

	@Test
	void mapWithoutSessionRedirectsToTheLoginPage() {
		Page page = context.newPage();

		page.navigate(baseUrl + "/map.html");

		PlaywrightAssertions.assertThat(page).hasURL(Pattern.compile(".*/index\\.html$"));
	}

	@Test
	void wrongPasswordKeepsTheUserOnTheLoginPage() {
		User courier = arrange("Duarte Lima", Role.COURIER, false);
		Page page = context.newPage();

		login(page, courier.getEmail(), "password-errada");

		PlaywrightAssertions.assertThat(page.locator("#msg")).hasText("Email ou password incorretos.");
		PlaywrightAssertions.assertThat(page).hasURL(Pattern.compile(".*/index\\.html$"));
	}

	@Test
	void suspendedAccountCannotLogIn() {
		User suspended = arrange("Sara Melo", Role.COURIER, true);
		Page page = context.newPage();

		login(page, suspended.getEmail(), PASSWORD);

		PlaywrightAssertions.assertThat(page.locator("#msg")).containsText("suspensa");
		PlaywrightAssertions.assertThat(page).hasURL(Pattern.compile(".*/index\\.html$"));
	}

	@Test
	void courierCannotOpenTheAdministrationPage() {
		User courier = arrange("Tomás Reis", Role.COURIER, false);
		Page page = context.newPage();
		login(page, courier.getEmail(), PASSWORD);
		PlaywrightAssertions.assertThat(page).hasURL(Pattern.compile(".*/map\\.html"));

		page.navigate(baseUrl + "/admin-users.html");

		PlaywrightAssertions.assertThat(page).hasURL(Pattern.compile(".*/profile\\.html"));
		PlaywrightAssertions.assertThat(page.getByRole(AriaRole.LINK,
				new Page.GetByRoleOptions().setName("Gestão de contas"))).hasCount(0);
	}

	@Test
	void administratorSuspendsACourierAndTheCourierIsBlocked() {
		User admin = arrange("Helena Faria", Role.ADMIN, false);
		User courier = arrange("Nuno Batista", Role.COURIER, false);

		Page adminPage = context.newPage();
		login(adminPage, admin.getEmail(), PASSWORD);
		PlaywrightAssertions.assertThat(adminPage).hasURL(Pattern.compile(".*/admin-users\\.html"));
		adminPage.getByLabel("Pesquisar contas").fill(courier.getEmail());

		Locator row = adminPage.locator("tr").filter(new Locator.FilterOptions().setHasText(courier.getEmail()));
		row.getByRole(AriaRole.BUTTON, new Locator.GetByRoleOptions().setName("Suspender")).click();

		// O que o administrador vê ...
		PlaywrightAssertions.assertThat(row.locator(".badge")).hasText("Suspensa");
		// ... e o que ficou guardado
		assertThat(users.findByEmail(courier.getEmail()).orElseThrow().isSuspended()).isTrue();

		// A conta suspensa já não consegue entrar
		Page courierPage = context.newPage();
		login(courierPage, courier.getEmail(), PASSWORD);
		PlaywrightAssertions.assertThat(courierPage.locator("#msg")).containsText("suspensa");
	}

	private User arrange(String name, Role role, boolean suspended) {
		User user = new User(name, "e2e-" + UUID.randomUUID() + "@mober.test",
				passwordEncoder.encode(PASSWORD), role);
		user.setSuspended(suspended);
		return users.save(user);
	}

	private void login(Page page, String email, String password) {
		page.navigate(baseUrl + "/index.html");
		page.getByLabel("Email").fill(email);
		page.getByLabel("Password").fill(password);
		page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Entrar")).click();
	}
}
