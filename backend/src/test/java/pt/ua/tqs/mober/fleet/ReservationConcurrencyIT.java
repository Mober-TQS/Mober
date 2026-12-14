package pt.ua.tqs.mober.fleet;

import java.math.BigDecimal;
import java.util.List;
import java.util.concurrent.*;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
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
class ReservationConcurrencyIT {
    @Autowired ReservationService service;
    @Autowired ReservationRepository reservations;
    @Autowired BicycleRepository bicycles;
    @Autowired HubRepository hubs;
    @Autowired UserRepository users;
    @Autowired JdbcTemplate jdbc;
    User first;
    User second;

    @AfterEach
    void cleanUp() {
        jdbc.update("delete from maintenance_ticket");
        jdbc.update("delete from fault_report");
        jdbc.update("delete from pickup_command");
        jdbc.update("delete from pickup_attempt");
        jdbc.update("delete from payment");
        jdbc.update("delete from telemetry_receipt");
        jdbc.update("delete from usage_period");
        jdbc.update("delete from usage");
        reservations.deleteAll();
        jdbc.update("delete from deposit_authorization");
        bicycles.deleteAll();
        hubs.deleteAll();
        users.deleteAll();
    }

    @BeforeEach
    void setup() {
        cleanUp();
        first = users.saveAndFlush(new User("First", "reservation-first@example.org", "hash", Role.COURIER));
        second = users.saveAndFlush(new User("Second", "reservation-second@example.org", "hash", Role.COURIER));
        Hub hub = hubs.saveAndFlush(new Hub("race", "Race", new BigDecimal("40"), new BigDecimal("-8"), 4));
        Bicycle one = new Bicycle("race-1", hub);
        Bicycle two = new Bicycle("race-2", hub);
        one.setBatteryPercent(new BigDecimal("75"));
        two.setBatteryPercent(new BigDecimal("75"));
        bicycles.saveAllAndFlush(List.of(one, two));
    }

    @Test
    void twoUsersCannotReserveTheSameBicycle() throws Exception {
        race(() -> service.create(first.getId(), "race-1"), () -> service.create(second.getId(), "race-1"), "BICYCLE_NOT_ELIGIBLE");
    }

    @Test
    void oneUserCannotReserveTwoBicycles() throws Exception {
        race(() -> service.create(first.getId(), "race-1"), () -> service.create(first.getId(), "race-2"), "ACTIVE_RESERVATION_EXISTS");
    }

    void race(Callable<?> firstAction, Callable<?> secondAction, String expectedCode) throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            Callable<String> runFirst = () -> run(start, firstAction);
            Callable<String> runSecond = () -> run(start, secondAction);
            Future<String> firstResult = executor.submit(runFirst);
            Future<String> secondResult = executor.submit(runSecond);
            start.countDown();
            assertThat(List.of(firstResult.get(10, TimeUnit.SECONDS), secondResult.get(10, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder("CREATED", expectedCode);
            assertThat(reservations.count()).isEqualTo(1);
        }
    }

    private String run(CountDownLatch start, Callable<?> action) throws Exception {
        start.await();
        try {
            action.call();
            return "CREATED";
        } catch (ReservationConflict conflict) {
            return conflict.code();
        }
    }
}
