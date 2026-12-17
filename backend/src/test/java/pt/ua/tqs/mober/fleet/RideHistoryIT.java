package pt.ua.tqs.mober.fleet;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

import pt.ua.tqs.mober.TestDatabaseConfig;
import pt.ua.tqs.mober.user.Role;
import pt.ua.tqs.mober.user.User;
import pt.ua.tqs.mober.user.UserRepository;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@Import(TestDatabaseConfig.class)
class RideHistoryIT {

	private static final Instant T0 = Instant.parse("2026-12-10T08:00:00Z");
	private static final Duration MAX_DURATION = Duration.ofHours(10);

	@Autowired
	RideHistoryService rideHistory;

	@Autowired
	UsageRepository usages;

	@Autowired
	UsagePeriodRepository periods;

	@Autowired
	PaymentRepository payments;

	@Autowired
	DepositAuthorizationRepository deposits;

	@Autowired
	BicycleRepository bicycles;

	@Autowired
	HubRepository hubs;

	@Autowired
	UserRepository users;

	@Autowired
	JdbcTemplate jdbc;

	private User courier;
	private User other;
	private Hub hubA;
	private Hub hubB;
	private Bicycle bike1;
	private Bicycle bike2;

	@BeforeEach
	void setup() {
		clean();
		courier = users.saveAndFlush(new User("Estafeta", "hist-it-1@example.org", "hash", Role.COURIER));
		other = users.saveAndFlush(new User("Outro", "hist-it-2@example.org", "hash", Role.COURIER));
		hubA = hubs.saveAndFlush(new Hub("hub-hist-a", "Fórum", new BigDecimal("40.6"), new BigDecimal("-8.6"), 4));
		hubB = hubs.saveAndFlush(new Hub("hub-hist-b", "Estação", new BigDecimal("40.7"), new BigDecimal("-8.7"), 4));
		bike1 = bicycles.saveAndFlush(new Bicycle("bike-hist-1", hubA));
		bike2 = bicycles.saveAndFlush(new Bicycle("bike-hist-2", hubB));
	}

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
	void returnsCompletedRidesOrderedByEndedAtDescAndSupportsFaultClosedRide() {
		// Viagem mais antiga (devolvida normalmente com pagamento e caução libertada)
		DepositAuthorization dep1 = deposits.saveAndFlush(
				new DepositAuthorization("dep-it-1", courier, new BigDecimal("10.00"), T0));
		dep1.release(T0.plusSeconds(1800));
		deposits.saveAndFlush(dep1);

		Usage older = new Usage(courier, T0, MAX_DURATION,
				new BigDecimal("0.070"), new BigDecimal("2.00"), new BigDecimal("0.50"), "dep-it-1");
		older = usages.saveAndFlush(older);
		UsagePeriod olderPeriod = new UsagePeriod(older, bike1, null, hubA, T0);
		olderPeriod.addDistanceKm(new BigDecimal("3.4500"));
		olderPeriod.end(T0.plusSeconds(1800), hubB);
		periods.saveAndFlush(olderPeriod);
		older.end(T0.plusSeconds(1800), BigDecimal.ZERO, new BigDecimal("0.24"), "ret-it-1");
		older = usages.saveAndFlush(older);
		payments.saveAndFlush(new Payment("pay-it-1", courier, older, null, Payment.Type.RIDE_CHARGE,
				new BigDecimal("0.24"), Payment.Status.SUCCEEDED, null, T0.plusSeconds(1805)));

		// Viagem mais recente (fechada por avaria: returnHub == null, totalCost == null)
		Instant t1 = T0.plusSeconds(3600);
		Usage faultClosed = new Usage(courier, t1, MAX_DURATION,
				new BigDecimal("0.070"), new BigDecimal("2.00"), BigDecimal.ZERO, null);
		faultClosed = usages.saveAndFlush(faultClosed);
		UsagePeriod faultPeriod = new UsagePeriod(faultClosed, bike2, null, hubB, t1);
		faultPeriod.addDistanceKm(new BigDecimal("1.1000"));
		faultPeriod.end(t1.plusSeconds(600));
		periods.saveAndFlush(faultPeriod);
		faultClosed.end(t1.plusSeconds(600));
		faultClosed = usages.saveAndFlush(faultClosed);

		// Viagem ativa (não deve aparecer) e viagem de outro estafeta (não deve aparecer)
		Instant t2 = T0.plusSeconds(7200);
		usages.saveAndFlush(new Usage(courier, t2, MAX_DURATION));
		Usage otherRide = usages.saveAndFlush(new Usage(other, t0OrLater(t2), MAX_DURATION));
		otherRide.end(t2.plusSeconds(300), BigDecimal.ZERO, new BigDecimal("1.00"), "ret-other");
		usages.saveAndFlush(otherRide);

		List<RideHistoryService.CompletedRideView> history = rideHistory.historyForUser(courier.getId());

		assertThat(history).hasSize(2);
		assertThat(history.get(0).id()).isEqualTo(faultClosed.getId());
		assertThat(history.get(0).returnHub()).isNull();
		assertThat(history.get(0).pickupHub()).isEqualTo(new RideService.HubView("hub-hist-b", "Estação"));
		assertThat(history.get(0).bicycleFleetId()).isEqualTo("bike-hist-2");
		assertThat(history.get(0).distanceKm()).isEqualByComparingTo("1.10");
		assertThat(history.get(0).totalCost()).isEqualByComparingTo("0.00");
		assertThat(history.get(0).lateFeeAmount()).isEqualByComparingTo("0.00");
		assertThat(history.get(0).paymentStatus()).isEqualTo("SUCCEEDED");
		assertThat(history.get(0).depositStatus()).isEqualTo("NONE");
		assertThat(history.get(0).depositAmount()).isEqualByComparingTo("0.00");

		assertThat(history.get(1).id()).isEqualTo(older.getId());
		assertThat(history.get(1).pickupHub()).isEqualTo(new RideService.HubView("hub-hist-a", "Fórum"));
		assertThat(history.get(1).returnHub()).isEqualTo(new RideService.HubView("hub-hist-b", "Estação"));
		assertThat(history.get(1).distanceKm()).isEqualByComparingTo("3.45");
		assertThat(history.get(1).totalCost()).isEqualByComparingTo("0.24");
		assertThat(history.get(1).paymentStatus()).isEqualTo("SUCCEEDED");
		assertThat(history.get(1).depositStatus()).isEqualTo("RELEASED");
		assertThat(history.get(1).depositAmount()).isEqualByComparingTo("10.00");
	}

	private static Instant t0OrLater(Instant instant) {
		return instant.plusSeconds(10);
	}
}
