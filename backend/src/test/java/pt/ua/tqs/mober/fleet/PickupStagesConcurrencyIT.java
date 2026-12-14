package pt.ua.tqs.mober.fleet;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.*;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import pt.ua.tqs.mober.TestDatabaseConfig;
import pt.ua.tqs.mober.user.*;
import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@Import(TestDatabaseConfig.class)
class PickupStagesConcurrencyIT {
    @Autowired UserRepository users;
    @Autowired HubRepository hubs;
    @Autowired BicycleRepository bicycles;
    @Autowired PickupPreparationService preparation;
    @Autowired PickupStages stages;
    @Autowired PickupRecovery recovery;
    @Autowired JdbcTemplate jdbc;

    @AfterEach
    void cleanUp() {
        jdbc.update("delete from payment where user_id in (select id from users where email = ?)", "pickup-stage-race@example.org");
        jdbc.update("delete from telemetry_receipt where bicycle_id in (select id from bicycle where fleet_id = ?)", "pickup-stage-race-bike");
        jdbc.update("delete from usage_period where usage_id in (select id from usage where user_id in (select id from users where email = ?))", "pickup-stage-race@example.org");
        jdbc.update("update pickup_attempt set usage_id = null where user_id in (select id from users where email = ?)", "pickup-stage-race@example.org");
        jdbc.update("delete from usage where user_id in (select id from users where email = ?)", "pickup-stage-race@example.org");
        jdbc.update("delete from pickup_command where attempt_id in (select id from pickup_attempt where user_id in (select id from users where email = ?))", "pickup-stage-race@example.org");
        jdbc.update("delete from pickup_attempt where user_id in (select id from users where email = ?)", "pickup-stage-race@example.org");
        jdbc.update("delete from deposit_authorization where user_id in (select id from users where email = ?)", "pickup-stage-race@example.org");
        jdbc.update("delete from bicycle where fleet_id = ?", "pickup-stage-race-bike");
        jdbc.update("delete from hub where identifier = ?", "pickup-stage-race-hub");
        jdbc.update("delete from users where email = ?", "pickup-stage-race@example.org");
    }

    private final UUID key = UUID.randomUUID();

    @Test
    void concurrentRequestsCreateOneDepositAndOneCommand() throws Exception {
        User user = users.saveAndFlush(new User("Race", "pickup-stage-race@example.org", "hash", Role.COURIER));
        Hub hub = hubs.saveAndFlush(new Hub("pickup-stage-race-hub", "Pickup Stage Race", BigDecimal.ZERO, BigDecimal.ZERO, 2));
        Bicycle bicycle = new Bicycle("pickup-stage-race-bike", hub);
        bicycle.setBatteryPercent(new BigDecimal("80"));
        bicycles.saveAndFlush(bicycle);
        preparation.prepare(key, user.getId(), "pickup-stage-race-bike", null, null);
        CountDownLatch start = new CountDownLatch(1);
        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            Callable<PickupStages.Command> task = () -> { start.await(); return stages.authorizeAndPrepare(key, user.getId()); };
            Future<PickupStages.Command> a = executor.submit(task);
            Future<PickupStages.Command> b = executor.submit(task);
            start.countDown();
            var first = a.get(15, TimeUnit.SECONDS);
            var second = b.get(15, TimeUnit.SECONDS);
            assertThat((first == null ? 0 : 1) + (second == null ? 0 : 1)).isEqualTo(1);
            assertThat(jdbc.queryForObject("select count(*) from deposit_authorization where operation_key = ?",
                    Integer.class, key.toString())).isEqualTo(1);
            assertThat(stages.status(key, user.getId()).status()).isEqualTo(PickupAttempt.Status.DESBLOQUEIO_PENDENTE);
        }
    }

    @Test
    void simultaneousReconciliationsPrepareOnlyOneRetry() throws Exception {
        User user = users.saveAndFlush(new User("Race", "pickup-stage-race@example.org", "hash", Role.COURIER));
        Hub hub = hubs.saveAndFlush(new Hub("pickup-stage-race-hub", "Pickup Stage Race", BigDecimal.ZERO, BigDecimal.ZERO, 2));
        Bicycle bicycle = new Bicycle("pickup-stage-race-bike", hub);
        bicycle.setBatteryPercent(new BigDecimal("80"));
        bicycles.saveAndFlush(bicycle);
        preparation.prepare(key, user.getId(), "pickup-stage-race-bike", null, null);
        var original = stages.authorizeAndPrepare(key, user.getId());
        stages.recordResult(key, user.getId(), original.commandId(),
                new MqttUnlockAdapter.Result(MqttUnlockAdapter.Status.UNKNOWN, "TIMEOUT"));
        CountDownLatch start = new CountDownLatch(1);
        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            Callable<PickupStages.Command> task = () -> { start.await(); return stages.prepareReconciliation(key, user.getId()); };
            Future<PickupStages.Command> a = executor.submit(task);
            Future<PickupStages.Command> b = executor.submit(task);
            start.countDown();
            var first = a.get(15, TimeUnit.SECONDS);
            var second = b.get(15, TimeUnit.SECONDS);
            assertThat((first == null ? 0 : 1) + (second == null ? 0 : 1)).isEqualTo(1);
            assertThat(stages.status(key, user.getId()).status()).isEqualTo(PickupAttempt.Status.DESBLOQUEIO_PENDENTE);
        }
    }
    @Test
    void expiredLeaseCanBeClaimedOnceAndOldResultIsIgnored() throws Exception {
        User user = users.saveAndFlush(new User("Race", "pickup-stage-race@example.org", "hash", Role.COURIER));
        Hub hub = hubs.saveAndFlush(new Hub("pickup-stage-race-hub", "Pickup Stage Race", BigDecimal.ZERO, BigDecimal.ZERO, 2));
        Bicycle bicycle = new Bicycle("pickup-stage-race-bike", hub);
        bicycle.setBatteryPercent(new BigDecimal("80"));
        bicycles.saveAndFlush(bicycle);
        preparation.prepare(key, user.getId(), "pickup-stage-race-bike", null, null);
        var original = stages.authorizeAndPrepare(key, user.getId());
        assertThat(stages.prepareReconciliation(key, user.getId())).isNull();
        jdbc.update("update pickup_attempt set command_lease_until = ? where request_key = ?",
                java.sql.Timestamp.from(java.time.Instant.now().minusSeconds(1)), key.toString());
        CountDownLatch start = new CountDownLatch(1);
        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            Callable<PickupStages.Command> task = () -> { start.await(); return stages.prepareReconciliation(key, user.getId()); };
            Future<PickupStages.Command> a = executor.submit(task);
            Future<PickupStages.Command> b = executor.submit(task);
            start.countDown();
            var first = a.get(15, TimeUnit.SECONDS);
            var second = b.get(15, TimeUnit.SECONDS);
            assertThat((first == null ? 0 : 1) + (second == null ? 0 : 1)).isEqualTo(1);
            var recovered = first != null ? first : second;
            assertThat(recovered.commandId()).isNotEqualTo(original.commandId());
            var stale = stages.recordResult(key, user.getId(), original.commandId(),
                    new MqttUnlockAdapter.Result(MqttUnlockAdapter.Status.COMPLETED, null));
            assertThat(stale.status()).isEqualTo(PickupAttempt.Status.DESBLOQUEIO_PENDENTE);
            assertThat(stale.commandId()).isEqualTo(recovered.commandId().toString());
            assertThat(jdbc.queryForObject("select count(*) from pickup_command where attempt_id = (select id from pickup_attempt where request_key = ?)",
                    Integer.class, key.toString())).isEqualTo(2);
            assertThat(jdbc.queryForObject("select outcome from pickup_command where command_id = ?",
                    String.class, original.commandId().toString())).isEqualTo("UNKNOWN");
        }
    }

    @Test
    void competingRecoveriesClaimExpiredAttemptOnlyOnce() throws Exception {
        User user = users.saveAndFlush(new User("Race", "pickup-stage-race@example.org", "hash", Role.COURIER));
        Hub hub = hubs.saveAndFlush(new Hub("pickup-stage-race-hub", "Pickup Stage Race", BigDecimal.ZERO, BigDecimal.ZERO, 2));
        Bicycle bicycle = new Bicycle("pickup-stage-race-bike", hub);
        bicycle.setBatteryPercent(new BigDecimal("80"));
        bicycles.saveAndFlush(bicycle);
        preparation.prepare(key, user.getId(), "pickup-stage-race-bike", null, null);
        stages.authorizeAndPrepare(key, user.getId());
        var now = java.time.Instant.now();
        jdbc.update("update pickup_attempt set command_lease_until = ? where request_key = ?",
                java.sql.Timestamp.from(now.minusSeconds(1)), key.toString());
        CountDownLatch start = new CountDownLatch(1);
        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            Callable<Boolean> task = () -> { start.await(); return stages.claimRecovery(key, user.getId(), now, java.time.Duration.ofSeconds(30)); };
            Future<Boolean> a = executor.submit(task);
            Future<Boolean> b = executor.submit(task);
            start.countDown();
            assertThat((a.get(15, TimeUnit.SECONDS) ? 1 : 0) + (b.get(15, TimeUnit.SECONDS) ? 1 : 0)).isEqualTo(1);
            assertThat(stages.claimRecovery(key, user.getId(), now, java.time.Duration.ofSeconds(30))).isFalse();
            assertThat(stages.claimRecovery(key, user.getId(), now.plusSeconds(31), java.time.Duration.ofSeconds(30))).isTrue();
        }
    }

    @Test
    void recoveryCompletesPersistedUnlockAfterInterruption() {
        User user = users.saveAndFlush(new User("Race", "pickup-stage-race@example.org", "hash", Role.COURIER));
        Hub hub = hubs.saveAndFlush(new Hub("pickup-stage-race-hub", "Pickup Stage Race", BigDecimal.ZERO, BigDecimal.ZERO, 2));
        Bicycle bicycle = new Bicycle("pickup-stage-race-bike", hub);
        bicycle.setBatteryPercent(new BigDecimal("80"));
        bicycles.saveAndFlush(bicycle);
        preparation.prepare(key, user.getId(), "pickup-stage-race-bike", null, null);
        var command = stages.authorizeAndPrepare(key, user.getId());
        stages.recordResult(key, user.getId(), command.commandId(),
                new MqttUnlockAdapter.Result(MqttUnlockAdapter.Status.COMPLETED, null));
        recovery.recover();
        assertThat(stages.status(key, user.getId()).status()).isEqualTo(PickupAttempt.Status.CONCLUIDA);
        assertThat(jdbc.queryForObject("select count(*) from usage where user_id = ?", Integer.class, user.getId())).isEqualTo(1);
        recovery.recover();
        assertThat(jdbc.queryForObject("select count(*) from usage where user_id = ?", Integer.class, user.getId())).isEqualTo(1);
    }

    @Test
    void recoveryCompensatesConfirmedRefusal() {
        User user = users.saveAndFlush(new User("Race", "pickup-stage-race@example.org", "hash", Role.COURIER));
        Hub hub = hubs.saveAndFlush(new Hub("pickup-stage-race-hub", "Pickup Stage Race", BigDecimal.ZERO, BigDecimal.ZERO, 2));
        Bicycle bicycle = new Bicycle("pickup-stage-race-bike", hub);
        bicycle.setBatteryPercent(new BigDecimal("80"));
        bicycles.saveAndFlush(bicycle);
        preparation.prepare(key, user.getId(), "pickup-stage-race-bike", null, null);
        var command = stages.authorizeAndPrepare(key, user.getId());
        stages.recordResult(key, user.getId(), command.commandId(),
                new MqttUnlockAdapter.Result(MqttUnlockAdapter.Status.REJECTED, "FAULT"));
        recovery.recover();
        assertThat(stages.status(key, user.getId()).status()).isEqualTo(PickupAttempt.Status.RECUSADA);
        assertThat(jdbc.queryForObject("select status from deposit_authorization where operation_key = ?", String.class, key.toString())).isEqualTo("RELEASED");
    }

    @Test
    void recoveryIgnoresFreshPreparedAttempt() {
        User user = users.saveAndFlush(new User("Race", "pickup-stage-race@example.org", "hash", Role.COURIER));
        Hub hub = hubs.saveAndFlush(new Hub("pickup-stage-race-hub", "Pickup Stage Race", BigDecimal.ZERO, BigDecimal.ZERO, 2));
        Bicycle bicycle = new Bicycle("pickup-stage-race-bike", hub);
        bicycle.setBatteryPercent(new BigDecimal("80"));
        bicycles.saveAndFlush(bicycle);
        preparation.prepare(key, user.getId(), "pickup-stage-race-bike", null, null);

        recovery.recover();

        assertThat(stages.status(key, user.getId()).status()).isEqualTo(PickupAttempt.Status.PREPARADA);
        assertThat(jdbc.queryForObject("select pending_bicycle_id from pickup_attempt where request_key = ?",
                Long.class, key.toString())).isEqualTo(bicycle.getId());
    }

    @Test
    void recoveryExpiresStalePreparedAttemptWithoutTouchingDepositsAndFreesResources() {
        User user = users.saveAndFlush(new User("Race", "pickup-stage-race@example.org", "hash", Role.COURIER));
        Hub hub = hubs.saveAndFlush(new Hub("pickup-stage-race-hub", "Pickup Stage Race", BigDecimal.ZERO, BigDecimal.ZERO, 2));
        Bicycle bicycle = new Bicycle("pickup-stage-race-bike", hub);
        bicycle.setBatteryPercent(new BigDecimal("80"));
        bicycles.saveAndFlush(bicycle);
        preparation.prepare(key, user.getId(), "pickup-stage-race-bike", null, null);
        jdbc.update("update pickup_attempt set created_at = ? where request_key = ?",
                Timestamp.from(Instant.now().minus(Duration.ofMinutes(5))), key.toString());

        recovery.recover();

        assertThat(stages.status(key, user.getId()).status()).isEqualTo(PickupAttempt.Status.RECUSADA);
        assertThat(jdbc.queryForObject("select pending_user_id from pickup_attempt where request_key = ?",
                Long.class, key.toString())).isNull();
        assertThat(jdbc.queryForObject("select pending_bicycle_id from pickup_attempt where request_key = ?",
                Long.class, key.toString())).isNull();
        assertThat(jdbc.queryForObject("select pending_pickup_key from bicycle where fleet_id = ?",
                String.class, "pickup-stage-race-bike")).isNull();
        assertThat(jdbc.queryForObject("select count(*) from deposit_authorization where operation_key = ?",
                Integer.class, key.toString())).isEqualTo(0);

        UUID nextKey = UUID.randomUUID();
        preparation.prepare(nextKey, user.getId(), "pickup-stage-race-bike", null, null);
        assertThat(stages.status(nextKey, user.getId()).status()).isEqualTo(PickupAttempt.Status.PREPARADA);
    }

}
