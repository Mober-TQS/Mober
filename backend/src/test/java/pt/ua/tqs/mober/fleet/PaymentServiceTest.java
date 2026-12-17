package pt.ua.tqs.mober.fleet;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import pt.ua.tqs.mober.user.Role;
import pt.ua.tqs.mober.user.User;
import pt.ua.tqs.mober.user.UserRepository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:paymentservice;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.jpa.hibernate.ddl-auto=create-drop"
})
@Transactional
class PaymentServiceTest {

    @Autowired PaymentService paymentService;
    @Autowired PaymentRepository payments;
    @Autowired DepositAuthorizationRepository deposits;
    @Autowired SimulatedPaymentGateway gateway;
    @Autowired SimulatedDepositService depositService;
    @Autowired UserRepository users;
    @Autowired UsageRepository usages;

    User courier;
    User other;

    @BeforeEach
    void setup() {
        gateway.reset();
        depositService.reset();
        courier = users.saveAndFlush(new User("Courier", "pay-courier@example.org", "hash", Role.COURIER));
        other = users.saveAndFlush(new User("Other", "pay-other@example.org", "hash", Role.COURIER));
    }

    @AfterEach
    void tearDown() {
        gateway.reset();
        depositService.reset();
    }

    @Test
    void chargeIsIdempotentByKeyAndRejectsDifferentUser() {
        Usage usage = usages.saveAndFlush(new Usage(courier, Instant.now(), java.time.Duration.ofHours(10)));
        Payment first = paymentService.chargeRide(courier, usage, new BigDecimal("3.50"), "idem-ride-1");
        Payment second = paymentService.chargeRide(courier, usage, new BigDecimal("3.50"), "idem-ride-1");

        assertThat(second.getId()).isEqualTo(first.getId());
        assertThat(payments.count()).isEqualTo(1);
        assertThat(first.getStatus()).isEqualTo(Payment.Status.SUCCEEDED);

        assertThatThrownBy(() -> paymentService.chargeRide(other, usage, new BigDecimal("3.50"), "idem-ride-1"))
                .isInstanceOf(RideConflict.class)
                .hasMessageContaining("outro utilizador");
    }

    @Test
    void keyAlreadyUsedByAnotherOperationIsAConflictAndChargesNothing() {
        Usage usage = usages.saveAndFlush(new Usage(courier, Instant.now(), java.time.Duration.ofHours(10)));
        paymentService.chargeReservationFee(courier, null, new BigDecimal("5.00"), "idem-shared-1");

        assertThatThrownBy(() -> paymentService.chargeRide(courier, usage, new BigDecimal("5.00"), "idem-shared-1"))
                .isInstanceOfSatisfying(RideConflict.class,
                        e -> assertThat(e.code()).isEqualTo("IDEMPOTENCY_KEY_CONFLICT"));
        assertThatThrownBy(() -> paymentService.refundReservationDifference(courier, usage, new BigDecimal("5.00"), "idem-shared-1"))
                .isInstanceOf(RideConflict.class);
        assertThat(payments.count()).isEqualTo(1);
    }

    @Test
    void sameKeyForAnotherRideOrAmountIsAConflict() {
        Usage usage = usages.saveAndFlush(new Usage(courier, Instant.now(), java.time.Duration.ofHours(10)));
        paymentService.chargeRide(courier, usage, new BigDecimal("3.50"), "idem-ride-2");
        usage.end(Instant.now());
        usages.saveAndFlush(usage);
        Usage otherUsage = usages.saveAndFlush(new Usage(courier, Instant.now(), java.time.Duration.ofHours(10)));

        assertThatThrownBy(() -> paymentService.chargeRide(courier, usage, new BigDecimal("4.00"), "idem-ride-2"))
                .isInstanceOf(RideConflict.class);
        assertThatThrownBy(() -> paymentService.chargeRide(courier, otherUsage, new BigDecimal("3.50"), "idem-ride-2"))
                .isInstanceOf(RideConflict.class);
        assertThat(payments.count()).isEqualTo(1);
    }

    @Test
    void reservationFeeWithKeyOfARideChargeIsAReservationConflict() {
        Usage usage = usages.saveAndFlush(new Usage(courier, Instant.now(), java.time.Duration.ofHours(10)));
        paymentService.chargeRide(courier, usage, new BigDecimal("5.00"), "idem-ride-3");

        assertThatThrownBy(() -> paymentService.chargeReservationFee(courier, null, new BigDecimal("5.00"), "idem-ride-3"))
                .isInstanceOfSatisfying(ReservationConflict.class,
                        e -> assertThat(e.code()).isEqualTo("IDEMPOTENCY_KEY_CONFLICT"));
        assertThat(payments.count()).isEqualTo(1);
    }

    @Test
    void failedNextChargeHookAffectsOnlyNextAttemptForThatUser() {
        Usage usage = usages.saveAndFlush(new Usage(courier, Instant.now(), java.time.Duration.ofHours(10)));
        gateway.failNextChargeForUser("PAY-COURIER@example.org");

        Payment failed = paymentService.chargeRide(courier, usage, new BigDecimal("2.10"), "fail-1");
        assertThat(failed.getStatus()).isEqualTo(Payment.Status.FAILED);

        Payment succeeded = paymentService.chargeRide(courier, usage, new BigDecimal("2.10"), "retry-1");
        assertThat(succeeded.getStatus()).isEqualTo(Payment.Status.SUCCEEDED);
    }

    @Test
    void historyIncludesPaymentsAndDepositEvents() {
        Usage usage = usages.saveAndFlush(new Usage(courier, Instant.now(), java.time.Duration.ofHours(10)));
        depositService.authorize("dep-hist-1", courier, new BigDecimal("10.00"));
        paymentService.refundReservationDifference(courier, usage, new BigDecimal("1.50"), "ref-1");
        depositService.release("dep-hist-1");

        DepositAuthorization captured = depositService.authorize("dep-hist-2", courier, new BigDecimal("15.00"));
        captured.capture(Instant.now());
        deposits.saveAndFlush(captured);

        List<PaymentService.PaymentView> history = paymentService.historyForUser(courier.getId());
        assertThat(history).extracting(PaymentService.PaymentView::type)
                .containsExactlyInAnyOrder(
                        "RESERVATION_REFUND",
                        "DEPOSIT_HOLD", "DEPOSIT_RELEASE",
                        "DEPOSIT_HOLD", "DEPOSIT_CAPTURE");
        assertThat(history).filteredOn(v -> v.type().equals("DEPOSIT_HOLD"))
                .extracting(PaymentService.PaymentView::status)
                .containsExactlyInAnyOrder("RELEASED", "CAPTURED");
        assertThat(history).filteredOn(v -> v.type().equals("DEPOSIT_CAPTURE"))
                .extracting(PaymentService.PaymentView::status)
                .containsExactly("CAPTURED");
    }
}
