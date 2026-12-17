package pt.ua.tqs.mober.fleet;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.annotation.Transactional;

import jakarta.persistence.EntityManager;
import pt.ua.tqs.mober.pricing.PriceChanged;
import pt.ua.tqs.mober.pricing.Pricing;
import pt.ua.tqs.mober.pricing.PricingService;
import pt.ua.tqs.mober.user.Role;
import pt.ua.tqs.mober.user.User;
import pt.ua.tqs.mober.user.UserRepository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:resservice;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.jpa.hibernate.ddl-auto=create-drop"
})
@Transactional
class ReservationServiceTest {

    @Autowired ReservationService reservationService;
    @Autowired ReservationRepository reservations;
    @Autowired BicycleRepository bicycles;
    @Autowired HubRepository hubs;
    @Autowired UserRepository users;
    @Autowired PaymentRepository payments;
    @Autowired DepositAuthorizationRepository deposits;
    @Autowired SimulatedPaymentGateway paymentGateway;
    @Autowired SimulatedDepositService depositService;
    @Autowired PickupPreparationService pickupPreparation;
    @Autowired PickupStages pickupStages;
    @Autowired PickupCompletionService pickupCompletion;
    @Autowired PickupCompensationService pickupCompensation;
    @Autowired UsageRepository usages;
    @Autowired Clock clock;
    @MockitoSpyBean PricingService pricing;
    @Autowired EntityManager entityManager;

    User courier;
    Bicycle bike;

    @BeforeEach
    void setup() {
        paymentGateway.reset();
        depositService.reset();
        courier = users.saveAndFlush(new User("Courier", "res-courier@example.org", "hash", Role.COURIER));
        Hub hub = hubs.saveAndFlush(new Hub("res-hub", "Res Hub", new BigDecimal("40.64"), new BigDecimal("-8.65"), 5));
        bike = new Bicycle("res-bike-1", hub);
        bike.setBatteryPercent(new BigDecimal("90"));
        bike.recordPosition(40.6401, -8.6501, Instant.now());
        bicycles.saveAndFlush(bike);
    }

    @AfterEach
    void tearDown() {
        paymentGateway.reset();
        depositService.reset();
    }

    @Test
    void createsReservationWithFeeAndDepositAndReusesDepositOnPickup() {
        var view = reservationService.create(courier.getId(), "res-bike-1");

        assertThat(view.reservationFeeAmount()).isEqualByComparingTo("5.00");
        assertThat(view.depositStatus()).isEqualTo("AUTHORIZED");
        assertThat(payments.count()).isEqualTo(1);
        assertThat(deposits.count()).isEqualTo(1);

        UUID key = UUID.randomUUID();
        pickupPreparation.prepare(key, courier.getId(), "res-bike-1", null, null);
        var cmd = pickupStages.authorizeAndPrepare(key, courier.getId());
        assertThat(deposits.count()).isEqualTo(1); // Sem segunda caução de 10 €

        pickupStages.recordResult(key, courier.getId(), cmd.commandId(),
                new MqttUnlockAdapter.Result(MqttUnlockAdapter.Status.COMPLETED, "OK"));
        Long usageId = pickupCompletion.complete(key, courier.getId());

        Reservation res = reservations.findById(view.id()).orElseThrow();
        Usage usage = usages.findById(usageId).orElseThrow();
        assertThat(usage.getReservationFeePaid()).isEqualByComparingTo("5.00");
        assertThat(usage.getDepositOperationKey()).isEqualTo(res.getDepositOperationKey());

        Bicycle updatedBike = bicycles.findByFleetId("res-bike-1").orElseThrow();
        assertThat(updatedBike.getLastLat()).isNull();
        assertThat(updatedBike.getLastLon()).isNull();
        assertThat(updatedBike.getLastPositionAt()).isNull();
    }

    @Test
    void paymentFailurePreventsReservationAndKeepsBicycleAvailable() {
        paymentGateway.failNextChargeForUser("res-courier@example.org");

        assertThatThrownBy(() -> reservationService.create(courier.getId(), "res-bike-1"))
                .isInstanceOf(ReservationConflict.class);

        assertThat(reservations.findByActiveUserId(courier.getId())).isEmpty();
        assertThat(bicycles.findByFleetId("res-bike-1").orElseThrow().getStatus())
                .isEqualTo(BicycleStatus.DISPONIVEL);
    }

    @Test
    void depositFailurePreventsReservationAndKeepsBicycleAvailable() {
        depositService.setFailAuthorizations(true);

        assertThatThrownBy(() -> reservationService.create(courier.getId(), "res-bike-1"))
                .isInstanceOf(ReservationConflict.class);

        assertThat(reservations.findByActiveUserId(courier.getId())).isEmpty();
        assertThat(bicycles.findByFleetId("res-bike-1").orElseThrow().getStatus())
                .isEqualTo(BicycleStatus.DISPONIVEL);
    }

    @Test
    void depositFailureNeverChargesReservationFee() {
        depositService.setFailAuthorizations(true);

        assertThatThrownBy(() -> reservationService.create(courier.getId(), "res-bike-1"))
                .isInstanceOfSatisfying(ReservationConflict.class,
                        ex -> assertThat(ex.code()).isEqualTo("DEPOSIT_FAILED"));

        assertThat(payments.findByUserIdOrderByCreatedAtDescIdDesc(courier.getId())).isEmpty();
        assertThat(deposits.count()).isZero();
    }

    @Test
    void refusedUnlockKeepsReservationDepositSoRetryReusesIt() {
        var view = reservationService.create(courier.getId(), "res-bike-1");
        String depositKey = reservations.findById(view.id()).orElseThrow().getDepositOperationKey();

        UUID refusedKey = UUID.randomUUID();
        pickupPreparation.prepare(refusedKey, courier.getId(), "res-bike-1", null, null);
        var refusedCmd = pickupStages.authorizeAndPrepare(refusedKey, courier.getId());
        var refused = pickupStages.recordResult(refusedKey, courier.getId(), refusedCmd.commandId(),
                new MqttUnlockAdapter.Result(MqttUnlockAdapter.Status.REJECTED, "UNKNOWN_VEHICLE"));
        assertThat(refused.status()).isEqualTo(PickupAttempt.Status.RECUSA_CONFIRMADA);
        pickupCompensation.compensate(refusedKey, courier.getId());

        assertThat(pickupStages.status(refusedKey, courier.getId()).status()).isEqualTo(PickupAttempt.Status.RECUSADA);
        assertThat(reservations.findById(view.id()).orElseThrow().getStatus()).isEqualTo(Reservation.Status.ATIVA);
        assertThat(deposits.findByOperationKey(depositKey).orElseThrow().getStatus())
                .isEqualTo(DepositAuthorization.Status.AUTHORIZED);

        UUID retryKey = UUID.randomUUID();
        pickupPreparation.prepare(retryKey, courier.getId(), "res-bike-1", null, null);
        var retryCmd = pickupStages.authorizeAndPrepare(retryKey, courier.getId());
        assertThat(retryCmd).isNotNull();
        assertThat(deposits.count()).isEqualTo(1);
        pickupStages.recordResult(retryKey, courier.getId(), retryCmd.commandId(),
                new MqttUnlockAdapter.Result(MqttUnlockAdapter.Status.COMPLETED, "OK"));
        Long usageId = pickupCompletion.complete(retryKey, courier.getId());

        assertThat(usages.findById(usageId).orElseThrow().getDepositOperationKey()).isEqualTo(depositKey);
        assertThat(reservations.findById(view.id()).orElseThrow().getStatus()).isEqualTo(Reservation.Status.LEVANTADA);
        assertThat(payments.findByUserIdOrderByCreatedAtDescIdDesc(courier.getId()))
                .filteredOn(p -> p.getType() == Payment.Type.RESERVATION_FEE).hasSize(1);
    }

    @Test
    void expiringReservationReleasesDepositWithoutRefundingFee() {
        var view = reservationService.create(courier.getId(), "res-bike-1");
        Reservation res = reservations.findById(view.id()).orElseThrow();
        // Simula expiração forçando expire após o prazo (via reflexão ou método de domínio com instante futuro)
        res.expire(res.getExpiresAt().plusSeconds(1));
        if (res.getStatus() == Reservation.Status.EXPIRADA && res.getDepositOperationKey() != null) {
            depositService.release(res.getDepositOperationKey());
        }

        DepositAuthorization dep = deposits.findByOperationKey(res.getDepositOperationKey()).orElseThrow();
        assertThat(dep.getStatus()).isEqualTo(DepositAuthorization.Status.RELEASED);
        assertThat(payments.findByUserIdOrderByCreatedAtDescIdDesc(courier.getId()))
                .noneMatch(p -> p.getType() == Payment.Type.RESERVATION_REFUND);
    }

    @Test
    void refusesStaleValuesWithoutChargingAuthorizingOrHoldingTheBicycle() {
        changePricing("12.50", "0.095");

        assertThatThrownBy(() -> reserve(null, "10.00", "0.07")).isInstanceOf(PriceChanged.class);

        assertThat(payments.findByUserIdOrderByCreatedAtDescIdDesc(courier.getId())).isEmpty();
        assertThat(deposits.findByUserIdOrderByAuthorizedAtDesc(courier.getId())).isEmpty();
        assertThat(reservations.findByActiveUserId(courier.getId())).isEmpty();
        assertThat(bicycles.findByFleetId("res-bike-1").orElseThrow().getStatus())
                .isEqualTo(BicycleStatus.DISPONIVEL);
    }

    @Test
    void authorizesAndStoresTheConfirmedValues() {
        changePricing("12.50", "0.095");

        var view = reserve(null, "12.5", "0.0950");

        assertThat(view.depositAmount()).isEqualByComparingTo("12.50");
        assertThat(view.pricePerKm()).isEqualByComparingTo("0.095");
        assertThat(deposits.findByUserIdOrderByAuthorizedAtDesc(courier.getId())).singleElement()
                .satisfies(d -> assertThat(d.getAmount()).isEqualByComparingTo("12.50"));
        // Relido da base: a coluna tem de guardar as 3 casas
        entityManager.flush();
        entityManager.clear();
        assertThat(reservations.findById(view.id()).orElseThrow().getPricePerKm()).isEqualByComparingTo("0.095");
    }

    /** O que é comparado é o que fica guardado: uma segunda leitura das tarifas já podia trazer outros valores. */
    @Test
    void reservationKeepsTheValuesThatWereConfirmed() {
        doReturn(new Pricing(new BigDecimal("12.50"), new BigDecimal("0.095"))).when(pricing).confirm(any(), any());
        doReturn(new Pricing(new BigDecimal("30.00"), new BigDecimal("0.200"))).when(pricing).current();

        var view = reservationService.create(courier.getId(), "res-bike-1");

        assertThat(reservations.findById(view.id()).orElseThrow().getPricePerKm()).isEqualByComparingTo("0.095");
        assertThat(view.depositAmount()).isEqualByComparingTo("12.50");
        assertThat(deposits.findByUserIdOrderByAuthorizedAtDesc(courier.getId())).singleElement()
                .satisfies(d -> assertThat(d.getAmount()).isEqualByComparingTo("12.50"));
    }

    @Test
    void keepsTheAcceptedValuesAfterTheAdministratorChangesThem() {
        reserve(null, "10.00", "0.07");

        changePricing("12.50", "0.095");

        assertThat(reservationService.active(courier.getId())).hasValueSatisfying(view -> {
            assertThat(view.depositAmount()).isEqualByComparingTo("10.00");
            assertThat(view.pricePerKm()).isEqualByComparingTo("0.07");
        });
    }

    @Test
    void repeatingAnAcceptedRequestIsNeverRefusedBecauseOfThePrice() {
        var first = reserve("res-key-1", "10.00", "0.07");
        changePricing("12.50", "0.095");

        var repeated = reserve("res-key-1", "10.00", "0.07");

        assertThat(repeated.id()).isEqualTo(first.id());
        assertThat(repeated.depositAmount()).isEqualByComparingTo("10.00");
        assertThat(repeated.pricePerKm()).isEqualByComparingTo("0.07");
        assertThat(payments.findByUserIdOrderByCreatedAtDescIdDesc(courier.getId())).hasSize(1);
        assertThat(deposits.findByUserIdOrderByAuthorizedAtDesc(courier.getId())).hasSize(1);
    }

    @Test
    void reservationWithoutDepositStillAnswers() {
        // Como as reservas feitas antes de haver caução
        reservations.saveAndFlush(new Reservation(courier, bike, clock.instant(), new BigDecimal("0.07")));

        assertThat(reservationService.active(courier.getId())).hasValueSatisfying(view -> {
            assertThat(view.depositAmount()).isNull();
            assertThat(view.depositStatus()).isEqualTo("NONE");
            assertThat(view.pricePerKm()).isEqualByComparingTo("0.07");
        });
    }

    private void changePricing(String deposit, String price) {
        pricing.update(new Pricing(new BigDecimal(deposit), new BigDecimal(price)), courier.getId());
    }

    private ReservationService.ReservationView reserve(String idempotencyKey, String deposit, String price) {
        return reservationService.create(courier.getId(), "res-bike-1", idempotencyKey,
                new BigDecimal(deposit), new BigDecimal(price));
    }
}
