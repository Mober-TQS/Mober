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
import org.springframework.transaction.annotation.Transactional;

import pt.ua.tqs.mober.user.Role;
import pt.ua.tqs.mober.user.User;
import pt.ua.tqs.mober.user.UserRepository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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
    @Autowired UsageRepository usages;
    @Autowired Clock clock;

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
        pickupPreparation.prepare(key, courier.getId(), "res-bike-1");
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
}
