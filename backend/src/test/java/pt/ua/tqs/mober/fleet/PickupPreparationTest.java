package pt.ua.tqs.mober.fleet;

import java.math.BigDecimal;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.annotation.Transactional;
import pt.ua.tqs.mober.pricing.Pricing;
import pt.ua.tqs.mober.pricing.PricingService;
import pt.ua.tqs.mober.user.Role;
import pt.ua.tqs.mober.user.User;
import pt.ua.tqs.mober.user.UserRepository;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;

@SpringBootTest(properties = {"spring.datasource.url=jdbc:h2:mem:pickup;DB_CLOSE_DELAY=-1", "spring.datasource.driver-class-name=org.h2.Driver", "spring.jpa.hibernate.ddl-auto=create-drop"})
@Transactional
class PickupPreparationTest {
    @Autowired PickupPreparationService preparation;
    @Autowired ReservationService reservations;
    @Autowired FleetService fleet;
    @Autowired UserRepository users;
    @Autowired HubRepository hubs;
    @Autowired BicycleRepository bicycles;
    @Autowired PickupAttemptRepository attempts;
    @Autowired PickupStages stages;
    @Autowired PickupCompletionService completion;
    @Autowired PickupCompensationService compensation;
    @Autowired DepositAuthorizationRepository deposits;
    @MockitoSpyBean PricingService pricing;
    private User first;
    private User second;

    @BeforeEach
    void setUp() {
        first = users.saveAndFlush(new User("First", "pickup-first@example.org", "hash", Role.COURIER));
        second = users.saveAndFlush(new User("Second", "pickup-second@example.org", "hash", Role.COURIER));
        Hub hub = hubs.saveAndFlush(new Hub("pickup-hub", "Pickup Hub", BigDecimal.ZERO, BigDecimal.ZERO, 4));
        Bicycle bike = new Bicycle("pickup-bike", hub);
        bike.setBatteryPercent(new BigDecimal("75"));
        bicycles.saveAndFlush(bike);
    }

    @Test
    void directPreparationIsIdempotentAndExcludesOtherOperations() {
        UUID key = UUID.randomUUID();
        preparation.prepare(key, first.getId(), "pickup-bike", null, null);
        preparation.prepare(key, first.getId(), "pickup-bike", null, null);
        assertThat(attempts.count()).isEqualTo(1);
        assertThat(bicycles.findByFleetId("pickup-bike").orElseThrow().isEligibleForBooking(new BigDecimal("75"))).isFalse();
        assertThatThrownBy(() -> preparation.prepare(UUID.randomUUID(), second.getId(), "pickup-bike", null, null))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> reservations.create(second.getId(), "pickup-bike"))
                .isInstanceOf(ReservationConflict.class);
        assertThatThrownBy(() -> fleet.recordBattery("pickup-bike", 80))
                .isInstanceOf(FleetException.NotAvailable.class);
    }

    /** O que é comparado é o que fica guardado: uma segunda leitura das tarifas já podia trazer outros valores. */
    @Test
    void directPickupKeepsTheValuesThatWereConfirmed() {
        doReturn(new Pricing(new BigDecimal("12.50"), new BigDecimal("0.095"))).when(pricing).confirm(any(), any());
        doReturn(new Pricing(new BigDecimal("30.00"), new BigDecimal("0.200"))).when(pricing).current();
        UUID key = UUID.randomUUID();

        PickupAttempt attempt = preparation.prepare(key, first.getId(), "pickup-bike", null, null);
        stages.authorizeAndPrepare(key, first.getId());

        assertThat(attempt.getPricePerKm()).isEqualByComparingTo("0.095");
        assertThat(attempt.getDepositAmount()).isEqualByComparingTo("12.50");
        assertThat(deposits.findByOperationKey(key.toString()).orElseThrow().getAmount())
                .isEqualByComparingTo("12.50");
    }

    @Test
    void allowsOwnReservationAndPreservesItDuringPendingPickup() {
        var reservation = reservations.create(first.getId(), "pickup-bike");
        preparation.prepare(UUID.randomUUID(), first.getId(), "pickup-bike", null, null);
        reservations.expire(reservation.id());
        assertThat(bicycles.findByFleetId("pickup-bike").orElseThrow().getStatus()).isEqualTo(BicycleStatus.RESERVADA);
        assertThat(attempts.count()).isEqualTo(1);
    }

    @Test
    void rejectsAnotherUsersReservation() {
        reservations.create(first.getId(), "pickup-bike");
        assertThatThrownBy(() -> preparation.prepare(UUID.randomUUID(), second.getId(), "pickup-bike", null, null))
                .isInstanceOf(IllegalStateException.class);
        assertThat(attempts.count()).isZero();
    }

    @Test
    void authorizesOnceAndRetainsUnknownUnlockForReconciliation() {
        UUID key = UUID.randomUUID();
        preparation.prepare(key, first.getId(), "pickup-bike", null, null);
        var command = stages.authorizeAndPrepare(key, first.getId());
        assertThat(command.vehicleId()).isEqualTo("pickup-bike");
        assertThat(stages.authorizeAndPrepare(key, first.getId())).isNull();
        assertThat(deposits.count()).isEqualTo(1);
        var stale = stages.recordResult(key, first.getId(), UUID.randomUUID(),
                new MqttUnlockAdapter.Result(MqttUnlockAdapter.Status.COMPLETED, null));
        assertThat(stale.status()).isEqualTo(PickupAttempt.Status.DESBLOQUEIO_PENDENTE);
        var result = stages.recordResult(key, first.getId(), command.commandId(),
                new MqttUnlockAdapter.Result(MqttUnlockAdapter.Status.UNKNOWN, "TIMEOUT"));
        assertThat(result.status()).isEqualTo(PickupAttempt.Status.RECONCILIACAO_PENDENTE);
        assertThat(bicycles.findByFleetId("pickup-bike").orElseThrow().hasPendingPickup()).isTrue();
        assertThat(stages.authorizeAndPrepare(key, first.getId())).isNull();
        assertThatThrownBy(() -> stages.status(key, second.getId())).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void completesConfirmedReservedPickupExactlyOnce() {
        var reservation = reservations.create(first.getId(), "pickup-bike");
        UUID key = UUID.randomUUID();
        preparation.prepare(key, first.getId(), "pickup-bike", null, null);
        var command = stages.authorizeAndPrepare(key, first.getId());
        assertThatThrownBy(() -> completion.complete(key, first.getId())).isInstanceOf(IllegalStateException.class);
        stages.recordResult(key, first.getId(), command.commandId(),
                new MqttUnlockAdapter.Result(MqttUnlockAdapter.Status.COMPLETED, null));
        Long rideId = completion.complete(key, first.getId());
        assertThat(completion.complete(key, first.getId())).isEqualTo(rideId);
        Bicycle bicycle = bicycles.findByFleetId("pickup-bike").orElseThrow();
        assertThat(bicycle.getStatus()).isEqualTo(BicycleStatus.EM_USO);
        assertThat(bicycle.getCurrentHub()).isNull();
        assertThat(bicycle.hasPendingPickup()).isFalse();
        assertThat(reservations.active(first.getId())).isEmpty();
        assertThat(reservation.id()).isNotNull();
    }

    @Test
    void confirmedRejectionReleasesDepositAndBicycleIdempotently() {
        UUID key = UUID.randomUUID();
        preparation.prepare(key, first.getId(), "pickup-bike", null, null);
        var command = stages.authorizeAndPrepare(key, first.getId());
        var result = stages.recordResult(key, first.getId(), command.commandId(),
                new MqttUnlockAdapter.Result(MqttUnlockAdapter.Status.REJECTED, "UNKNOWN_VEHICLE"));
        assertThat(result.status()).isEqualTo(PickupAttempt.Status.RECUSA_CONFIRMADA);
        compensation.compensate(key, first.getId());
        compensation.compensate(key, first.getId());
        assertThat(stages.status(key, first.getId()).status()).isEqualTo(PickupAttempt.Status.RECUSADA);
        assertThat(deposits.findByOperationKey(key.toString()).orElseThrow().getStatus())
                .isEqualTo(DepositAuthorization.Status.RELEASED);
        assertThat(bicycles.findByFleetId("pickup-bike").orElseThrow().hasPendingPickup()).isFalse();
    }

    @Test
    void reconciliationUsesNewCommandAndIgnoresOldResponse() {
        UUID key = UUID.randomUUID();
        preparation.prepare(key, first.getId(), "pickup-bike", null, null);
        var original = stages.authorizeAndPrepare(key, first.getId());
        stages.recordResult(key, first.getId(), original.commandId(),
                new MqttUnlockAdapter.Result(MqttUnlockAdapter.Status.UNKNOWN, "TIMEOUT"));
        var retry = stages.prepareReconciliation(key, first.getId());
        assertThat(retry.commandId()).isNotEqualTo(original.commandId());
        assertThat(stages.prepareReconciliation(key, first.getId())).isNull();
        var stale = stages.recordResult(key, first.getId(), original.commandId(),
                new MqttUnlockAdapter.Result(MqttUnlockAdapter.Status.COMPLETED, null));
        assertThat(stale.status()).isEqualTo(PickupAttempt.Status.DESBLOQUEIO_PENDENTE);
        var refused = stages.recordResult(key, first.getId(), retry.commandId(),
                new MqttUnlockAdapter.Result(MqttUnlockAdapter.Status.REJECTED, "FAULT"));
        assertThat(refused.status()).isEqualTo(PickupAttempt.Status.RECONCILIACAO_PENDENTE);
        assertThat(stages.prepareReconciliation(key, first.getId())).isNotNull();
        assertThatThrownBy(() -> compensation.compensate(key, first.getId())).isInstanceOf(IllegalStateException.class);
        assertThat(bicycles.findByFleetId("pickup-bike").orElseThrow().hasPendingPickup()).isTrue();
    }

    @Test
    void successfulReconciliationCanCompletePickup() {
        UUID key = UUID.randomUUID();
        preparation.prepare(key, first.getId(), "pickup-bike", null, null);
        var original = stages.authorizeAndPrepare(key, first.getId());
        stages.recordResult(key, first.getId(), original.commandId(),
                new MqttUnlockAdapter.Result(MqttUnlockAdapter.Status.UNKNOWN, "TIMEOUT"));
        var retry = stages.prepareReconciliation(key, first.getId());
        stages.recordResult(key, first.getId(), retry.commandId(),
                new MqttUnlockAdapter.Result(MqttUnlockAdapter.Status.COMPLETED, null));
        assertThat(completion.complete(key, first.getId())).isNotNull();
        assertThat(stages.status(key, first.getId()).status()).isEqualTo(PickupAttempt.Status.CONCLUIDA);
    }
    @Test
    void automaticReconciliationWaitsUntilPreviousCommandExpires() {
        UUID key = UUID.randomUUID();
        preparation.prepare(key, first.getId(), "pickup-bike", null, null);
        var original = stages.authorizeAndPrepare(key, first.getId());
        stages.recordResult(key, first.getId(), original.commandId(),
                new MqttUnlockAdapter.Result(MqttUnlockAdapter.Status.UNKNOWN, "TIMEOUT"));
        assertThat(stages.prepareAutomaticReconciliation(key, first.getId())).isNull();
        assertThat(stages.status(key, first.getId()).status()).isEqualTo(PickupAttempt.Status.RECONCILIACAO_PENDENTE);
    }

}
