package pt.ua.tqs.mober.user;

import java.util.UUID;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.crypto.password.PasswordEncoder;

import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.assertions.PlaywrightAssertions;
import com.microsoft.playwright.options.AriaRole;

import pt.ua.tqs.mober.TestDatabaseConfig;
import pt.ua.tqs.mober.support.web.Accessibility;
import pt.ua.tqs.mober.support.web.BrowserSupport;
import pt.ua.tqs.mober.support.web.LoginPage;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Testes de aceitação no browser: a aplicação real, a base de dados real e o browser (Playwright).
 * Os dados são preparados diretamente no repositório e o resto acontece pela interface.
 * Cada teste usa emails próprios e um browser context novo, por isso não dependem da ordem.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestDatabaseConfig.class)
class AccountWebIT extends BrowserSupport {

	private static final String PASSWORD = "password-de-teste";

	@Autowired
	UserRepository users;

	@Autowired
	PasswordEncoder passwordEncoder;

	@Test
	void visitorRegistersAndLogsInAsCourier() {
		String email = "register-" + UUID.randomUUID() + "@mober.test";
		page.navigate("/index.html");
		Accessibility.check(page);
		page.getByRole(AriaRole.MAIN).getByRole(AriaRole.LINK, new Locator.GetByRoleOptions().setName("Criar conta")).click();
		page.getByLabel("Nome").fill("Estafeta E2E");
		Accessibility.check(page);
		page.getByLabel("Email").fill(email);
		page.getByLabel("Password").fill(PASSWORD);
		page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Criar conta")).click();
		PlaywrightAssertions.assertThat(page.getByRole(AriaRole.STATUS))
				.hasText("Conta criada! Já podes iniciar sessão.");

		new LoginPage(page).login(email, PASSWORD);
		PlaywrightAssertions.assertThat(page).hasURL(Pattern.compile(".*/map\\.html"));
		PlaywrightAssertions.assertThat(page.locator("#topbar")).containsText("Estafeta E2E");
		page.getByRole(AriaRole.LINK, new Page.GetByRoleOptions().setName("Estafeta E2E")).click();
		PlaywrightAssertions.assertThat(page.locator("#profile")).containsText(email);
	}

	@Test
	void courierSeesTheirOwnProfileAfterLoggingIn() {
		User courier = arrange("Rita Costa", Role.COURIER, false);

		new LoginPage(page).login(courier.getEmail(), PASSWORD);

		PlaywrightAssertions.assertThat(page).hasURL(Pattern.compile(".*/map\\.html"));
		page.getByRole(AriaRole.LINK, new Page.GetByRoleOptions().setName("Rita Costa")).click();

		PlaywrightAssertions.assertThat(page).hasURL(Pattern.compile(".*/profile\\.html"));
		PlaywrightAssertions.assertThat(page.locator("#profile")).containsText("Rita Costa");
		PlaywrightAssertions.assertThat(page.locator("#profile")).containsText(courier.getEmail());
		Accessibility.check(page);
		// a página da conta não mostra role, estado nem ID
		PlaywrightAssertions.assertThat(page.locator("#profile dt")).hasText(new String[] { "Nome", "Email" });
	}

	@Test
	void courierSessionIsSharedWithTheMapAndSurvivesAReload() {
		User courier = arrange("Vera Pinto", Role.COURIER, false);
		new LoginPage(page).login(courier.getEmail(), PASSWORD);
		PlaywrightAssertions.assertThat(page).hasURL(Pattern.compile(".*/map\\.html"));

		page.reload();

		PlaywrightAssertions.assertThat(page.locator("#topbar")).containsText("Vera Pinto");
		PlaywrightAssertions.assertThat(page.locator("#notice"))
				.hasText(Pattern.compile("Disponibilidade obtida|Não foram encontrados postos"));
	}

	@Test
	void operatorGoesToTheirTicketsAfterLoggingIn() {
		User operator = arrange("Carlos Mendes", Role.OPERATOR, false);

		new LoginPage(page).login(operator.getEmail(), PASSWORD);

		PlaywrightAssertions.assertThat(page).hasURL(Pattern.compile(".*/operator-tickets\\.html"));
	}

	@Test
	void mapWithoutSessionRedirectsToTheLoginPage() {

		page.navigate("/map.html");

		PlaywrightAssertions.assertThat(page).hasURL(Pattern.compile(".*/index\\.html$"));
	}

	@Test
	void courierCanLogInUsingOnlyTheKeyboard() {
		User courier = arrange("Estafeta Teclado", Role.COURIER, false);
		page.navigate("/index.html");
		page.keyboard().press("Tab");
		PlaywrightAssertions.assertThat(page.getByText("Saltar para o conteúdo")).isFocused();
		page.keyboard().press("Enter");
		page.keyboard().press("Tab");
		PlaywrightAssertions.assertThat(page.getByLabel("Email")).isFocused();
		page.keyboard().type(courier.getEmail());
		page.keyboard().press("Tab");
		PlaywrightAssertions.assertThat(page.getByLabel("Password")).isFocused();
		page.keyboard().type(PASSWORD);
		page.keyboard().press("Tab");
		PlaywrightAssertions.assertThat(page.getByRole(AriaRole.BUTTON)).isFocused();
		page.keyboard().press("Enter");
		PlaywrightAssertions.assertThat(page.locator("#topbar")).containsText("Estafeta Teclado");
	}

	@Test
	void wrongPasswordKeepsTheUserOnTheLoginPage() {
		User courier = arrange("Duarte Lima", Role.COURIER, false);

		new LoginPage(page).login(courier.getEmail(), "password-errada");

		PlaywrightAssertions.assertThat(page.locator("#msg")).hasText("Email ou password incorretos.");
		PlaywrightAssertions.assertThat(page).hasURL(Pattern.compile(".*/index\\.html$"));
	}

	@Test
	void suspendedAccountCannotLogIn() {
		User suspended = arrange("Sara Melo", Role.COURIER, true);

		new LoginPage(page).login(suspended.getEmail(), PASSWORD);

		PlaywrightAssertions.assertThat(page.locator("#msg")).containsText("suspensa");
		PlaywrightAssertions.assertThat(page).hasURL(Pattern.compile(".*/index\\.html$"));
	}

	@Test
	void courierCannotOpenTheAdministrationPage() {
		User courier = arrange("Tomás Reis", Role.COURIER, false);
		new LoginPage(page).login(courier.getEmail(), PASSWORD);
		PlaywrightAssertions.assertThat(page).hasURL(Pattern.compile(".*/map\\.html"));

		page.navigate("/admin-users.html");

		PlaywrightAssertions.assertThat(page).hasURL(Pattern.compile(".*/profile\\.html"));
		PlaywrightAssertions.assertThat(page.getByRole(AriaRole.LINK,
				new Page.GetByRoleOptions().setName("Contas"))).hasCount(0);
	}

	@Test
	void administratorSuspendsACourierAndTheCourierIsBlocked() {
		User admin = arrange("Helena Faria", Role.ADMIN, false);
		User courier = arrange("Nuno Batista", Role.COURIER, false);

		Page adminPage = page;
		new LoginPage(adminPage).login(admin.getEmail(), PASSWORD);
		PlaywrightAssertions.assertThat(adminPage).hasURL(Pattern.compile(".*/admin-users\\.html"));
		adminPage.getByLabel("Pesquisar contas").fill(courier.getEmail());
		Accessibility.check(page);

		Locator row = adminPage.locator("tr").filter(new Locator.FilterOptions().setHasText(courier.getEmail()));
		row.getByRole(AriaRole.BUTTON, new Locator.GetByRoleOptions().setName("Suspender")).click();

		// O que o administrador vê ...
		PlaywrightAssertions.assertThat(row.locator(".badge")).hasText("Suspensa");
		// ... e o que ficou guardado
		assertThat(users.findByEmail(courier.getEmail()).orElseThrow().isSuspended()).isTrue();

		// A conta suspensa já não consegue entrar
		Page courierPage = newSession();
		new LoginPage(courierPage).login(courier.getEmail(), PASSWORD);
		PlaywrightAssertions.assertThat(courierPage.locator("#msg")).containsText("suspensa");
	}

	private User arrange(String name, Role role, boolean suspended) {
		User user = new User(name, "e2e-" + UUID.randomUUID() + "@mober.test",
				passwordEncoder.encode(PASSWORD), role);
		user.setSuspended(suspended);
		return users.save(user);
	}
}
