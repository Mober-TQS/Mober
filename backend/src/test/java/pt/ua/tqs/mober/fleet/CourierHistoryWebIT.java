package pt.ua.tqs.mober.fleet;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.regex.Pattern;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;

import com.microsoft.playwright.Page;
import com.microsoft.playwright.assertions.PlaywrightAssertions;
import com.microsoft.playwright.options.AriaRole;

import pt.ua.tqs.mober.TestDatabaseConfig;
import pt.ua.tqs.mober.support.web.Accessibility;
import pt.ua.tqs.mober.support.web.BrowserSupport;
import pt.ua.tqs.mober.support.web.LoginPage;
import pt.ua.tqs.mober.user.Role;
import pt.ua.tqs.mober.user.User;
import pt.ua.tqs.mober.user.UserRepository;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestDatabaseConfig.class)
class CourierHistoryWebIT extends BrowserSupport {

	private static final String PASSWORD = "password-de-teste";
	private static final Instant T0 = Instant.parse("2026-12-10T08:00:00Z");
	private static final Duration MAX_DURATION = Duration.ofHours(10);

	@Autowired
	UserRepository users;

	@Autowired
	PasswordEncoder passwordEncoder;

	@Autowired
	HubRepository hubs;

	@Autowired
	BicycleRepository bicycles;

	@Autowired
	DepositAuthorizationRepository deposits;

	@Autowired
	UsageRepository usages;

	@Autowired
	UsagePeriodRepository periods;

	@Autowired
	PaymentRepository payments;

	@Autowired
	JdbcTemplate jdbc;

	@AfterEach
	void clean() {
		jdbc.update("delete from maintenance_ticket");
		jdbc.update("delete from fault_report");
		jdbc.update("delete from pickup_command");
		jdbc.update("delete from pickup_attempt");
		jdbc.update("delete from payment");
		jdbc.update("delete from telemetry_receipt");
		periods.deleteAll();
		usages.deleteAll();
		jdbc.update("delete from reservation");
		deposits.deleteAll();
		bicycles.deleteAll();
		hubs.deleteAll();
		users.deleteAll();
	}

	@Test
	void courierNavigatesToHistoryAndSeesCompletedRidesPaymentsAndSummary() {
		User courier = createCourier("Estafeta Histórico");
		Hub hubA = hubs.saveAndFlush(new Hub("hub-web-a", "Fórum", new BigDecimal("40.6400"), new BigDecimal("-8.6500"), 4));
		Hub hubB = hubs.saveAndFlush(new Hub("hub-web-b", "Estação", new BigDecimal("40.6450"), new BigDecimal("-8.6450"), 4));
		Bicycle bike1 = bicycles.saveAndFlush(new Bicycle("bike-web-1", hubA));
		Bicycle bike2 = bicycles.saveAndFlush(new Bicycle("bike-web-2", hubB));

		DepositAuthorization deposit = deposits.saveAndFlush(
				new DepositAuthorization("dep-web-1", courier, new BigDecimal("10.00"), T0));
		deposit.release(T0.plusSeconds(1800));
		deposits.saveAndFlush(deposit);

		Usage normalRide = new Usage(courier, T0, MAX_DURATION,
				new BigDecimal("0.070"), new BigDecimal("2.00"), new BigDecimal("0.50"), "dep-web-1");
		normalRide = usages.saveAndFlush(normalRide);
		UsagePeriod normalPeriod = new UsagePeriod(normalRide, bike1, null, hubA, T0);
		normalPeriod.addDistanceKm(new BigDecimal("3.4500"));
		normalPeriod.end(T0.plusSeconds(1800), hubB);
		periods.saveAndFlush(normalPeriod);
		normalRide.end(T0.plusSeconds(1800), BigDecimal.ZERO, new BigDecimal("0.24"), "ret-web-1");
		normalRide = usages.saveAndFlush(normalRide);
		payments.saveAndFlush(new Payment("pay-web-1", courier, normalRide, null, Payment.Type.RIDE_CHARGE,
				new BigDecimal("0.24"), Payment.Status.SUCCEEDED, null, T0.plusSeconds(1805)));

		Instant t1 = T0.plusSeconds(3600);
		Usage faultRide = new Usage(courier, t1, MAX_DURATION,
				new BigDecimal("0.070"), new BigDecimal("2.00"), BigDecimal.ZERO, null);
		faultRide = usages.saveAndFlush(faultRide);
		UsagePeriod faultPeriod = new UsagePeriod(faultRide, bike2, null, hubB, t1);
		faultPeriod.addDistanceKm(new BigDecimal("1.1000"));
		faultPeriod.end(t1.plusSeconds(600));
		periods.saveAndFlush(faultPeriod);
		faultRide.end(t1.plusSeconds(600));
		usages.saveAndFlush(faultRide);

		new LoginPage(page).login(courier.getEmail(), PASSWORD);
		PlaywrightAssertions.assertThat(page).hasURL(Pattern.compile(".*/map\\.html"));

		page.getByRole(AriaRole.LINK, new Page.GetByRoleOptions().setName("Histórico").setExact(true)).click();
		PlaywrightAssertions.assertThat(page).hasURL(Pattern.compile(".*/courier-history\\.html"));

		PlaywrightAssertions.assertThat(page.locator("#stat-rides")).hasText("2");
		PlaywrightAssertions.assertThat(page.locator("#stat-spent")).hasText("0,24 €");
		PlaywrightAssertions.assertThat(page.locator("#stat-deposits-active")).hasText("0");
		PlaywrightAssertions.assertThat(page.locator("#stat-deposits-released")).hasText("1");

		PlaywrightAssertions.assertThat(page.locator("#rides-body")).containsText("bike-web-2");
		PlaywrightAssertions.assertThat(page.locator("#rides-body")).containsText("Devolução por avaria");
		PlaywrightAssertions.assertThat(page.locator("#rides-body")).containsText("1,10 km");
		PlaywrightAssertions.assertThat(page.locator("#rides-body")).containsText("bike-web-1");
		PlaywrightAssertions.assertThat(page.locator("#rides-body")).containsText("Fórum");
		PlaywrightAssertions.assertThat(page.locator("#rides-body")).containsText("Estação");
		PlaywrightAssertions.assertThat(page.locator("#rides-body")).containsText("3,45 km");
		PlaywrightAssertions.assertThat(page.locator("#rides-body")).containsText("0,24 €");
		PlaywrightAssertions.assertThat(page.locator("#rides-body")).containsText("10,00 €");
		PlaywrightAssertions.assertThat(page.locator("#rides-body")).containsText("Libertada");

		PlaywrightAssertions.assertThat(page.locator("#payments-body")).containsText("Viagem");
		PlaywrightAssertions.assertThat(page.locator("#payments-body")).containsText("0,24 €");
		PlaywrightAssertions.assertThat(page.locator("#payments-body")).containsText("Pago");
		PlaywrightAssertions.assertThat(page.locator("#payments-body")).containsText("Viagem #" + normalRide.getId());
		PlaywrightAssertions.assertThat(page.locator("#payments-body")).containsText("Autorização de caução");
		PlaywrightAssertions.assertThat(page.locator("#payments-body")).containsText("Libertação de caução");
		PlaywrightAssertions.assertThat(page.locator("#payments-body")).containsText("10,00 €");
		PlaywrightAssertions.assertThat(page.locator("#payments-body")).containsText("Libertada");

		Accessibility.check(page);
	}

	@Test
	void courierWithoutCompletedRidesSeesEmptyState() {
		User courier = createCourier("Estafeta Sem Viagens");

		new LoginPage(page).login(courier.getEmail(), PASSWORD);
		PlaywrightAssertions.assertThat(page).hasURL(Pattern.compile(".*/map\\.html"));

		page.getByRole(AriaRole.LINK, new Page.GetByRoleOptions().setName("Histórico").setExact(true)).click();
		PlaywrightAssertions.assertThat(page).hasURL(Pattern.compile(".*/courier-history\\.html"));

		PlaywrightAssertions.assertThat(page.locator("#stat-rides")).hasText("0");
		PlaywrightAssertions.assertThat(page.locator("#stat-spent")).hasText("0,00 €");
		PlaywrightAssertions.assertThat(page.locator("#stat-deposits-active")).hasText("0");
		PlaywrightAssertions.assertThat(page.locator("#stat-deposits-released")).hasText("0");

		PlaywrightAssertions.assertThat(page.locator("#rides-body")).containsText("Ainda não tens viagens concluídas.");
		PlaywrightAssertions.assertThat(page.locator("#payments-body")).containsText("Ainda não existem pagamentos ou cauções registados.");

		Accessibility.check(page);
	}

	private User createCourier(String name) {
		String email = "courier-hist-" + UUID.randomUUID() + "@mober.test";
		return users.saveAndFlush(new User(name, email, passwordEncoder.encode(PASSWORD), Role.COURIER));
	}
}
