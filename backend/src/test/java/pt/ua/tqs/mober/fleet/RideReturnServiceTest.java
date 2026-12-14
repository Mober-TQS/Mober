package pt.ua.tqs.mober.fleet;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import pt.ua.tqs.mober.user.Role;
import pt.ua.tqs.mober.user.User;
import pt.ua.tqs.mober.user.UserRepository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:ridereturn;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.jpa.hibernate.ddl-auto=create-drop"
})
@Transactional
class RideReturnServiceTest {

    @Autowired RideReturnService returnService;
    @Autowired UserRepository users;
    @Autowired HubRepository hubs;
    @Autowired BicycleRepository bicycles;
    @Autowired UsageRepository usages;
    @Autowired UsagePeriodRepository periods;
    @Autowired PaymentRepository payments;
    @Autowired DepositAuthorizationRepository deposits;
    @Autowired SimulatedDepositService depositService;
    @Autowired SimulatedPaymentGateway gateway;
    @Autowired PaymentService paymentService;
    @Autowired JdbcTemplate jdbc;

    User courier;
    Hub originHub;
    Hub destHub;
    Hub fullHub;
    Bicycle bike;

    @BeforeEach
    void setup() {
        gateway.reset();
        depositService.reset();
        courier = users.saveAndFlush(new User("Courier", "ret-courier@example.org", "hash", Role.COURIER));
        originHub = hubs.saveAndFlush(new Hub("ret-origin", "Origin", new BigDecimal("40.64"), new BigDecimal("-8.65"), 5));
        destHub = hubs.saveAndFlush(new Hub("ret-dest", "Dest", new BigDecimal("40.65"), new BigDecimal("-8.66"), 3));
        fullHub = hubs.saveAndFlush(new Hub("ret-full", "Full", new BigDecimal("40.66"), new BigDecimal("-8.67"), 1));
        bicycles.saveAndFlush(new Bicycle("ret-blocker", fullHub));

        bike = new Bicycle("ret-bike", originHub);
        bike.setStatus(BicycleStatus.EM_USO);
        bike.setCurrentHub(null);
        bike.recordPosition(40.6500, -8.6600, Instant.now());
        bicycles.saveAndFlush(bike);
    }

    @AfterEach
    void tearDown() {
        gateway.reset();
        depositService.reset();
    }

    @Test
    void lateFeeCalculationRoundsUpByStartedHour() {
        Instant due = Instant.parse("2026-12-10T20:00:00Z");
        BigDecimal rate = new BigDecimal("2.00");

        assertThat(RideReturnService.computeLateFee(due, due, rate)).isEqualByComparingTo("0.00");
        assertThat(RideReturnService.computeLateFee(due, due.plusSeconds(1), rate)).isEqualByComparingTo("2.00");
        assertThat(RideReturnService.computeLateFee(due, due.plusSeconds(3600), rate)).isEqualByComparingTo("2.00");
        assertThat(RideReturnService.computeLateFee(due, due.plusSeconds(3601), rate)).isEqualByComparingTo("4.00");
    }

    @Test
    void returnsRideChargesDifferenceReleasesDepositAndIsIdempotent() {
        depositService.authorize("dep-ret-1", courier, new BigDecimal("10.00"));
        Usage usage = usages.saveAndFlush(new Usage(
                courier, Instant.now().minusSeconds(600), Duration.ofHours(10),
                new BigDecimal("0.07"), new BigDecimal("2.00"), new BigDecimal("5.00"), "dep-ret-1"));
        UsagePeriod period = new UsagePeriod(usage, bike, null, originHub, Instant.now().minusSeconds(600));
        period.addDistanceKm(new BigDecimal("100.0000")); // 100 km * 0.07 = 7.00 €
        periods.saveAndFlush(period);

        RideReturnSummaryView summary = returnService.returnRide(courier.getId(), "ret-dest", "ret-key-1");

        assertThat(summary.distanceKm()).isEqualByComparingTo("100.00");
        assertThat(summary.totalCost()).isEqualByComparingTo("7.00");
        assertThat(summary.reservationFeeApplied()).isEqualByComparingTo("5.00");
        assertThat(summary.chargedAmount()).isEqualByComparingTo("2.00");
        assertThat(summary.refundedAmount()).isEqualByComparingTo("0.00");
        assertThat(summary.paymentStatus()).isEqualTo("SUCCEEDED");
        assertThat(summary.depositStatus()).isEqualTo("RELEASED");

        Bicycle returned = bicycles.findByFleetId("ret-bike").orElseThrow();
        assertThat(returned.getStatus()).isEqualTo(BicycleStatus.DISPONIVEL);
        assertThat(returned.getCurrentHub().getIdentifier()).isEqualTo("ret-dest");
        assertThat(returned.getLastLat()).isNull();

        // Retry após Usage.activeUserId == null deve devolver o mesmo 200 sem 404 nem dupla cobrança
        RideReturnSummaryView retry = returnService.returnRide(courier.getId(), "ret-dest", "ret-key-1");
        assertThat(retry).isEqualTo(summary);
        assertThat(payments.count()).isEqualTo(1);
    }

    @Test
    void refundsDifferenceWhenTotalCostIsBelowReservationFee() {
        depositService.authorize("dep-ret-2", courier, new BigDecimal("10.00"));
        Usage usage = usages.saveAndFlush(new Usage(
                courier, Instant.now().minusSeconds(600), Duration.ofHours(10),
                new BigDecimal("0.07"), new BigDecimal("2.00"), new BigDecimal("5.00"), "dep-ret-2"));
        UsagePeriod period = new UsagePeriod(usage, bike, null, originHub, Instant.now().minusSeconds(600));
        period.addDistanceKm(new BigDecimal("10.0000")); // 10 km * 0.07 = 0.70 €
        periods.saveAndFlush(period);

        RideReturnSummaryView summary = returnService.returnRide(courier.getId(), "ret-dest", "ret-key-2");

        assertThat(summary.totalCost()).isEqualByComparingTo("0.70");
        assertThat(summary.chargedAmount()).isEqualByComparingTo("0.00");
        assertThat(summary.refundedAmount()).isEqualByComparingTo("4.30");
        assertThat(summary.paymentStatus()).isEqualTo("SUCCEEDED");
        assertThat(summary.depositStatus()).isEqualTo("RELEASED");
    }

    @Test
    void failedFinalPaymentKeepsReturnConfirmedAndAllowsIdempotentRetry() {
        depositService.authorize("dep-ret-3", courier, new BigDecimal("10.00"));
        Usage usage = usages.saveAndFlush(new Usage(
                courier, Instant.now().minusSeconds(600), Duration.ofHours(10),
                new BigDecimal("0.07"), new BigDecimal("2.00"), new BigDecimal("5.00"), "dep-ret-3"));
        UsagePeriod period = new UsagePeriod(usage, bike, null, originHub, Instant.now().minusSeconds(600));
        period.addDistanceKm(new BigDecimal("100.0000"));
        periods.saveAndFlush(period);

        gateway.failNextChargeForUser("ret-courier@example.org");
        RideReturnSummaryView failedSummary = returnService.returnRide(courier.getId(), "ret-dest", "ret-key-3");

        assertThat(failedSummary.paymentStatus()).isEqualTo("FAILED");
        assertThat(failedSummary.depositStatus()).isEqualTo("AUTHORIZED");
        assertThat(bicycles.findByFleetId("ret-bike").orElseThrow().getStatus()).isEqualTo(BicycleStatus.DISPONIVEL);

        RideReturnSummaryView retrySummary = returnService.retryPayment(courier.getId(), "retry-key-3");
        assertThat(retrySummary.paymentStatus()).isEqualTo("SUCCEEDED");
        assertThat(retrySummary.chargedAmount()).isEqualByComparingTo("2.00");
        assertThat(retrySummary.depositStatus()).isEqualTo("RELEASED");

        // Retry idempotente com a mesma chave
        RideReturnSummaryView idempotentRetry = returnService.retryPayment(courier.getId(), "retry-key-3");
        assertThat(idempotentRetry).isEqualTo(retrySummary);
    }

    @Test
    void retryWithTheKeyOfTheReservationFeeChargesTheRideInsteadOfReusingTheFee() {
        paymentService.chargeReservationFee(courier, null, new BigDecimal("5.00"), "shared-key-1");
        depositService.authorize("dep-ret-4", courier, new BigDecimal("10.00"));
        Usage usage = usages.saveAndFlush(new Usage(
                courier, Instant.now().minusSeconds(600), Duration.ofHours(10),
                new BigDecimal("0.07"), new BigDecimal("2.00"), new BigDecimal("5.00"), "dep-ret-4"));
        UsagePeriod period = new UsagePeriod(usage, bike, null, originHub, Instant.now().minusSeconds(600));
        period.addDistanceKm(new BigDecimal("100.0000"));
        periods.saveAndFlush(period);
        gateway.failNextChargeForUser("ret-courier@example.org");
        returnService.returnRide(courier.getId(), "ret-dest", "ret-key-4");

        RideReturnSummaryView retry = returnService.retryPayment(courier.getId(), "shared-key-1");

        assertThat(retry.paymentStatus()).isEqualTo("SUCCEEDED");
        assertThat(retry.chargedAmount()).isEqualByComparingTo("2.00");
        assertThat(retry.depositStatus()).isEqualTo("RELEASED");
        assertThat(payments.findByUsageIdOrderByCreatedAtDescIdDesc(usage.getId()))
                .extracting(Payment::getStatus)
                .containsExactly(Payment.Status.SUCCEEDED, Payment.Status.FAILED);
    }

    @Test
    void retryPaysAnOlderUnpaidRideAfterTheNewerOneIsSettled() {
        Usage older = usages.saveAndFlush(new Usage(courier, Instant.now().minusSeconds(7200), Duration.ofHours(10)));
        gateway.failNextChargeForUser("ret-courier@example.org");
        paymentService.chargeRide(courier, older, new BigDecimal("1.50"), "older-charge");
        older.end(Instant.now().minusSeconds(3600));
        usages.saveAndFlush(older);
        Usage newer = usages.saveAndFlush(new Usage(courier, Instant.now().minusSeconds(1800), Duration.ofHours(10)));
        gateway.failNextChargeForUser("ret-courier@example.org");
        paymentService.chargeRide(courier, newer, new BigDecimal("2.50"), "newer-charge");
        newer.end(Instant.now().minusSeconds(600));
        usages.saveAndFlush(newer);

        RideReturnSummaryView first = returnService.retryPayment(courier.getId(), "retry-newer");
        RideReturnSummaryView second = returnService.retryPayment(courier.getId(), "retry-older");

        assertThat(first.usageId()).isEqualTo(newer.getId());
        assertThat(first.chargedAmount()).isEqualByComparingTo("2.50");
        assertThat(second.usageId()).isEqualTo(older.getId());
        assertThat(second.paymentStatus()).isEqualTo("SUCCEEDED");
        assertThat(second.chargedAmount()).isEqualByComparingTo("1.50");
        assertThatThrownBy(() -> returnService.retryPayment(courier.getId(), "retry-none"))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
    }

    @Test
    void billsTheDistanceRecordedAfterThePeriodWasFirstLoaded() {
        Usage usage = usages.saveAndFlush(new Usage(
                courier, Instant.now().minusSeconds(600), Duration.ofHours(10),
                new BigDecimal("0.07"), new BigDecimal("2.00"), BigDecimal.ZERO, null));
        UsagePeriod period = new UsagePeriod(usage, bike, null, originHub, Instant.now().minusSeconds(600));
        period.addDistanceKm(new BigDecimal("100.0000"));
        periods.saveAndFlush(period);
        // Telemetria concorrente: a distância muda na base de dados sem passar por esta instância do período.
        jdbc.update("update usage_period set distance_km = ? where id = ?", new BigDecimal("150.0000"), period.getId());

        RideReturnSummaryView summary = returnService.returnRide(courier.getId(), "ret-dest", "ret-key-5");

        assertThat(summary.distanceKm()).isEqualByComparingTo("150.00");
        assertThat(summary.totalCost()).isEqualByComparingTo("10.50");
    }

    @Test
    void rejectsAKeyThatDoesNotFitTheReturnPrefixWithBadRequest() {
        Usage usage = usages.saveAndFlush(new Usage(
                courier, Instant.now().minusSeconds(600), Duration.ofHours(10)));
        UsagePeriod period = new UsagePeriod(usage, bike, null, originHub, Instant.now().minusSeconds(600));
        period.addDistanceKm(new BigDecimal("10.0000")); // 0,70 € cobrados com a chave "return:" + chave do cliente
        periods.saveAndFlush(period);
        String tooLong = "k".repeat(RideReturnService.MAX_CLIENT_KEY_LENGTH + 1);

        assertThatThrownBy(() -> returnService.returnRide(courier.getId(), "ret-dest", tooLong))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));
        assertThatThrownBy(() -> returnService.retryPayment(courier.getId(), tooLong))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));
        assertThat(usages.findByActiveUserId(courier.getId())).isPresent();

        String longest = "k".repeat(RideReturnService.MAX_CLIENT_KEY_LENGTH);
        RideReturnSummaryView summary = returnService.returnRide(courier.getId(), "ret-dest", longest);
        assertThat(summary.chargedAmount()).isEqualByComparingTo("0.70");
        assertThat(payments.findByIdempotencyKey(RideReturnService.RETURN_KEY_PREFIX + longest)).isPresent();
    }

    @Test
    void rejectsReturnToFullHubWithConflict() {
        Usage usage = usages.saveAndFlush(new Usage(
                courier, Instant.now().minusSeconds(600), Duration.ofHours(10)));
        periods.saveAndFlush(new UsagePeriod(usage, bike, null, originHub, Instant.now().minusSeconds(600)));

        assertThatThrownBy(() -> returnService.returnRide(courier.getId(), "ret-full", "ret-full-1"))
                .isInstanceOf(RideConflict.class)
                .hasMessageContaining("cheio");

        assertThat(usages.findByActiveUserId(courier.getId())).isPresent();
        assertThat(bicycles.findByFleetId("ret-bike").orElseThrow().getStatus()).isEqualTo(BicycleStatus.EM_USO);
    }
}
