package pt.ua.tqs.mober.maintenance;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.regex.Pattern;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;

import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Playwright;
import com.microsoft.playwright.Route;
import com.microsoft.playwright.options.AriaRole;

import pt.ua.tqs.mober.TestDatabaseConfig;
import pt.ua.tqs.mober.fleet.Bicycle;
import pt.ua.tqs.mober.fleet.BicycleRepository;
import pt.ua.tqs.mober.fleet.BicycleStatus;
import pt.ua.tqs.mober.fleet.FleetTestData;
import pt.ua.tqs.mober.fleet.Hub;
import pt.ua.tqs.mober.fleet.HubRepository;
import pt.ua.tqs.mober.user.Role;
import pt.ua.tqs.mober.user.User;
import pt.ua.tqs.mober.user.UserRepository;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;

/** As páginas de tickets, no browser: a do administrador (US-ADM-02) e a do operador (US-OP-01, US-OP-02). */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestDatabaseConfig.class)
class TicketWebIT {

	@LocalServerPort
	int port;

	@Autowired
	TicketRepository tickets;

	@Autowired
	BicycleRepository bicycles;

	@Autowired
	HubRepository hubs;

	@Autowired
	UserRepository users;

	@Autowired
	PasswordEncoder encoder;

	@Autowired
	JdbcTemplate jdbc;

	private final String unique = UUID.randomUUID().toString().substring(0, 8);
	private Playwright playwright;
	private Page page;
	private Hub hub;

	@BeforeEach
	void openBrowser() {
		hub = hubs.save(new Hub("hub-" + unique, "Hub " + unique, new BigDecimal("40.6"), new BigDecimal("-8.6"), 5));
		playwright = Playwright.create();
		page = playwright.chromium().launch().newPage();
		page.route(url -> !url.startsWith("http://localhost"), Route::abort);
	}

	@AfterEach
	void cleanUp() {
		playwright.close();
		tickets.deleteAll();
		jdbc.update("delete from fault_report");
		jdbc.update("delete from pickup_command");
		jdbc.update("delete from pickup_attempt");
		jdbc.update("delete from payment");
		jdbc.update("delete from telemetry_receipt");
		jdbc.update("delete from usage_period");
		jdbc.update("delete from usage");
		jdbc.update("delete from reservation");
		jdbc.update("delete from deposit_authorization");
		bicycles.deleteAll();
		hubs.deleteAll();
	}

	@Test
	void administratorCreatesAndAssignsATicket() {
		bicycles.save(new Bicycle("bike-" + unique, hub));
		String operator = account("Carlos " + unique, Role.OPERATOR).getName();
		logIn(Role.ADMIN);
		page.getByRole(AriaRole.LINK, new Page.GetByRoleOptions().setName("Tickets")).click();

		page.getByLabel("Bicicleta").selectOption("bike-" + unique);
		page.getByLabel("Tipo").selectOption("AVARIA");
		page.getByLabel("Descrição").fill("<b>Travões</b> gastos");
		page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Criar ticket")).click();

		Locator row = row("bike-" + unique);
		assertThat(row).containsText("<b>Travões</b> gastos"); // como texto, e não como HTML
		assertThat(row).containsText("Por atribuir");
		assertThat(row).containsText("Dentro do prazo");
		row.locator("select").selectOption(new com.microsoft.playwright.options.SelectOption().setLabel(operator));
		row.getByRole(AriaRole.BUTTON).click();

		assertThat(row).containsText("Em curso");
		assertThat(row.getByRole(AriaRole.BUTTON)).hasText("Reatribuir");
		assertThat(page.locator("#s-progress")).hasText("1");
	}

	@Test
	void ticketsAtRiskOrLateStandOut() {
		TicketTestData.dueIn(tickets, bicycles.save(new Bicycle("risco-" + unique, hub)), 60);
		TicketTestData.dueIn(tickets, bicycles.save(new Bicycle("atraso-" + unique, hub)), -60);
		TicketTestData.closedOnTime(tickets, bicycles.save(new Bicycle("feito-" + unique, hub)));
		logIn(Role.ADMIN);
		page.navigate(url("admin-tickets.html"));

		assertThat(page.locator("#tickets-body tr")).hasCount(3);
		assertThat(page.locator("#tickets-body tr").first()).containsText("atraso-" + unique);
		assertThat(row("atraso-" + unique)).hasClass("sla-ATRASADO");
		assertThat(row("risco-" + unique)).hasClass("sla-EM_RISCO");
		assertThat(row("feito-" + unique)).containsText("Cumprido");
		assertThat(page.locator("#s-risk")).hasText("1");
		assertThat(page.locator("#s-late")).hasText("1");

		page.getByLabel("SLA", new Page.GetByLabelOptions().setExact(true)).selectOption("EM_RISCO");

		assertThat(page.locator("#tickets-body tr")).hasCount(1);
		assertThat(row("risco-" + unique)).isVisible();
	}

	@Test
	void anOperatorCannotOpenThePage() {
		logIn(Role.OPERATOR);

		page.navigate(url("admin-tickets.html"));

		assertThat(page).hasURL(Pattern.compile(".*/profile\\.html"));
		// só com o menu já desenhado é que a falta do link prova alguma coisa
		assertThat(page.getByRole(AriaRole.LINK, new Page.GetByRoleOptions().setName("Perfil"))).isVisible();
		assertThat(page.locator("#topbar a[href='admin-tickets.html']")).hasCount(0);
		assertThat(page.getByRole(AriaRole.LINK, new Page.GetByRoleOptions().setName("Contas"))).hasCount(0);
		assertThat(page.getByRole(AriaRole.LINK, new Page.GetByRoleOptions().setName("Tickets")))
				.hasAttribute("href", "operator-tickets.html");
	}

	@Test
	void anOperatorListsProblemsAndClaimsAnOpenTicket() {
		Hub hub = hubs.save(new Hub("hub-op-" + unique, "Hub Operador", new BigDecimal("40.64"), new BigDecimal("-8.65"), 4));
		Bicycle bike = bicycles.save(new Bicycle("bike-op-" + unique, hub));
		Ticket open = TicketTestData.dueIn(tickets, bike, 20);

		logIn(Role.OPERATOR);
		page.navigate(url("operator-tickets.html"));

		assertThat(page.locator("#s-open")).hasText("1");
		assertThat(page.locator("#s-mine")).hasText("0");
		assertThat(page.locator("#s-bikes")).hasText("1");
		assertThat(page.locator("#bikes-body")).containsText("bike-op-" + unique);
		assertThat(page.locator("#hubs-body")).containsText("Hub Operador");

		row(open.getId().toString()).getByRole(AriaRole.BUTTON, new Locator.GetByRoleOptions().setName("Assumir ticket")).click();

		assertThat(page.locator("#tickets-msg")).containsText("assumido");
		assertThat(page.locator("#s-open")).hasText("0");
		assertThat(page.locator("#s-mine")).hasText("1");
		page.getByLabel("Vista").selectOption("MINE");
		assertThat(row(open.getId().toString())).isVisible();
	}

	@Test
	void anOperatorClosesAClaimedTicketFromThePage() {
		Ticket open = TicketTestData.dueIn(tickets, bicycles.save(new Bicycle("bike-fecho-" + unique, hub)), 60);
		String id = open.getId().toString();
		logIn(Role.OPERATOR);
		page.navigate(url("operator-tickets.html"));
		row(id).getByRole(AriaRole.BUTTON, new Locator.GetByRoleOptions().setName("Assumir ticket")).click();
		assertThat(page.locator("#s-mine")).hasText("1");

		page.getByLabel("Vista").selectOption("MINE");
		row(id).getByRole(AriaRole.BUTTON, new Locator.GetByRoleOptions().setName("Fechar ticket")).click();
		page.getByLabel("Notas da reparação").fill("Travões afinados");
		page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Confirmar fecho")).click();

		assertThat(page.locator("#tickets-msg")).containsText("fechado");
		assertThat(page.locator("#s-mine")).hasText("0");
		page.getByLabel("Vista").selectOption("ALL");
		assertThat(row(id)).containsText("Concluído");
		assertThat(row(id)).containsText("Travões afinados");
	}

	@ParameterizedTest
	@EnumSource(names = { "MANUTENCAO", "SUSPEITA_AVARIA" })
	void closingATicketOfABicycleOutsideAHubRequiresChoosingOne(BicycleStatus status) {
		Ticket open = TicketTestData.dueIn(tickets, bicycles.save(new Bicycle("bike-fora-" + unique, hub)), 60);
		FleetTestData.putInStateOfAnotherFlow(bicycles, "bike-fora-" + unique, status);
		String id = open.getId().toString();
		claimAndOpenCloseForm(id);
		Locator hubChoice = page.getByLabel("Hub onde deixas a bicicleta");
		page.getByLabel("Notas da reparação").fill("Pneu trocado");

		assertThat(hubChoice).hasValue("");
		page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Confirmar fecho")).click();
		assertThat(page.locator("#close-hub:invalid")).hasCount(1);
		assertThat(page.locator("#close-card")).isVisible();

		hubChoice.selectOption(hub.getIdentifier());
		page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Confirmar fecho")).click();

		assertThat(page.locator("#tickets-msg")).containsText("fechado");
		assertThat(page.locator("#bikes-body")).containsText("Sem bicicletas com problemas");
	}

	@Test
	void withAnotherBlockingTicketTheFormDoesNotAskForAHub() {
		Bicycle bike = bicycles.save(new Bicycle("bike-duas-" + unique, hub));
		Ticket fault = TicketTestData.dueIn(tickets, bike, 60);
		tickets.save(new Ticket(bike, TicketType.ACIDENTE, TicketOrigin.MANUAL, "Queda", Instant.now(),
				Duration.ofHours(24)));
		FleetTestData.putInStateOfAnotherFlow(bicycles, "bike-duas-" + unique, BicycleStatus.MANUTENCAO);
		claimAndOpenCloseForm(fault.getId().toString());

		assertThat(page.getByLabel("Notas da reparação")).isVisible();
		assertThat(page.locator("#close-hub-field")).isHidden();
		page.getByLabel("Notas da reparação").fill("Travões afinados");
		page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Confirmar fecho")).click();

		assertThat(page.locator("#tickets-msg")).containsText("fechado");
	}

	@ParameterizedTest
	@EnumSource(names = { "COURIER", "ADMIN" })
	void onlyAnOperatorCanOpenTheMaintenancePage(Role role) {
		logIn(role);

		page.navigate(url("operator-tickets.html"));

		assertThat(page).hasURL(Pattern.compile(".*/profile\\.html"));
	}

	@Test
	void theAdministratorSeesTheRepairNotes() {
		Ticket ticket = TicketTestData.dueIn(tickets, bicycles.save(new Bicycle("notas-" + unique, hub)), 60);
		ticket.assignTo(account("Carlos " + unique, Role.OPERATOR));
		ticket.resolve("Corrente substituída", Instant.now());
		tickets.save(ticket);
		logIn(Role.ADMIN);

		page.navigate(url("admin-tickets.html"));

		assertThat(row("notas-" + unique)).containsText("Reparação: Corrente substituída");
	}

	private void claimAndOpenCloseForm(String id) {
		logIn(Role.OPERATOR);
		page.navigate(url("operator-tickets.html"));
		// com "#", para o número não coincidir com os dígitos de uma data ou do nome da bicicleta
		row("#" + id).getByRole(AriaRole.BUTTON, new Locator.GetByRoleOptions().setName("Assumir ticket")).click();
		assertThat(page.locator("#s-mine")).hasText("1");
		page.getByLabel("Vista").selectOption("MINE");
		row("#" + id).getByRole(AriaRole.BUTTON, new Locator.GetByRoleOptions().setName("Fechar ticket")).click();
	}

	private Locator row(String text) {
		return page.locator("#tickets-body tr").filter(new Locator.FilterOptions().setHasText(text));
	}

	private String url(String file) {
		return "http://localhost:" + port + "/" + file;
	}

	private User account(String name, Role role) {
		return users.save(new User(name, UUID.randomUUID() + "@mober.test", encoder.encode(unique), role));
	}

	private void logIn(Role role) {
		page.navigate(url("index.html"));
		page.locator("#email").fill(account("Conta " + unique, role).getEmail());
		page.locator("#password").fill(unique);
		page.locator("#submit-btn").click();
		page.waitForURL(Pattern.compile(".*/(admin-users|operator-tickets|map)\\.html"));
	}
}
