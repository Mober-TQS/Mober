package pt.ua.tqs.mober.fleet;

import java.math.BigDecimal;
import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import pt.ua.tqs.mober.user.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {"spring.datasource.url=jdbc:h2:mem:rideapi;DB_CLOSE_DELAY=-1", "spring.datasource.driver-class-name=org.h2.Driver", "spring.jpa.hibernate.ddl-auto=create-drop"})
@AutoConfigureMockMvc
class RideApiTest {
    @Autowired MockMvc mvc;
    @Autowired jakarta.persistence.EntityManager entityManager;
    @Autowired UserRepository users;
    @Autowired HubRepository hubs;
    @Autowired BicycleRepository bicycles;
    @Autowired UsageRepository rides;
    @Autowired UsagePeriodRepository periods;
    @Autowired JwtEncoder encoder;
    @Autowired FleetTelemetry telemetry;
    User courier;
    String courierToken;
    String otherToken;
    String adminToken;

    String token(User user) {
        var claims = JwtClaimsSet.builder().subject(user.getId().toString()).issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(600)).build();
        return encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims)).getTokenValue();
    }

    @BeforeEach
    void setup() {
        courier = users.saveAndFlush(new User("Courier", "ride-courier@example.org", "hash", Role.COURIER));
        courierToken = token(courier);
        otherToken = token(users.saveAndFlush(new User("Other", "ride-other@example.org", "hash", Role.COURIER)));
        adminToken = token(users.saveAndFlush(new User("Admin", "ride-admin@example.org", "hash", Role.ADMIN)));
    }

    @Test
    @Transactional
    void returnsOnlyOwnRideAndCurrentBicycle() throws Exception {
        Hub hub = hubs.saveAndFlush(new Hub("ride-hub", "Usage Hub", BigDecimal.ZERO, BigDecimal.ZERO, 3));
        Bicycle bike = new Bicycle("ride-bike", hub);
        bike.setBatteryPercent(new BigDecimal("15"));
        bike.setBatteryUpdatedAt(Instant.parse("2026-01-01T10:00:01Z"));
        bicycles.saveAndFlush(bike);
        Usage ride = rides.saveAndFlush(new Usage(courier, Instant.parse("2026-01-01T10:00:00Z"), java.time.Duration.ofHours(10)));
        periods.saveAndFlush(new UsagePeriod(ride, bike, null, hub, Instant.parse("2026-01-01T10:00:00Z")));
        mvc.perform(get("/api/rides/me/active").header("Authorization", "Bearer " + courierToken))
                .andExpect(status().isOk()).andExpect(jsonPath("$.bicycleFleetId").value("ride-bike"))
                .andExpect(jsonPath("$.batteryPercent").value(15));
        mvc.perform(get("/api/rides/me/active").header("Authorization", "Bearer " + otherToken))
                .andExpect(status().isNoContent());
    }

    @Test
    @Transactional
    void returnsActiveRideWithoutBicycleBetweenPeriods() throws Exception {
        rides.saveAndFlush(new Usage(courier, Instant.now(), java.time.Duration.ofHours(10)));
        mvc.perform(get("/api/rides/me/active").header("Authorization", "Bearer " + courierToken))
                .andExpect(status().isOk()).andExpect(jsonPath("$.bicycleFleetId").doesNotExist());
    }

    @Test
    @Transactional
    void requiresCourierAuthentication() throws Exception {
        mvc.perform(get("/api/rides/me/active")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/rides/me/active").header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isForbidden());
    }
    @Test
    @Transactional
    void distinguishesFreshStaleAndPreRideBatteryReadings() throws Exception {
        Instant now = Instant.now();
        Hub hub = hubs.saveAndFlush(new Hub("battery-hub", "Battery Hub", BigDecimal.ZERO, BigDecimal.ZERO, 3));
        Bicycle bike = new Bicycle("battery-bike", hub);
        bike.setBatteryPercent(new BigDecimal("45"));
        bike.setBatteryUpdatedAt(now);
        bicycles.saveAndFlush(bike);
        Usage ride = rides.saveAndFlush(new Usage(courier, now.minusSeconds(120), java.time.Duration.ofHours(10)));
        periods.saveAndFlush(new UsagePeriod(ride, bike, null, hub, now.minusSeconds(120)));
        mvc.perform(get("/api/rides/me/active").header("Authorization", "Bearer " + courierToken))
                .andExpect(status().isOk()).andExpect(jsonPath("$.batteryStatus").value("FRESH"))
                .andExpect(jsonPath("$.batteryAlert").value("NORMAL"));
        bike.setBatteryUpdatedAt(now.minusSeconds(60));
        bicycles.saveAndFlush(bike);
        mvc.perform(get("/api/rides/me/active").header("Authorization", "Bearer " + courierToken))
                .andExpect(status().isOk()).andExpect(jsonPath("$.batteryStatus").value("STALE"))
                .andExpect(jsonPath("$.batteryAlert").doesNotExist())
                .andExpect(jsonPath("$.batteryPercent").value(45));
        bike.setBatteryUpdatedAt(now.minusSeconds(121));
        bicycles.saveAndFlush(bike);
        mvc.perform(get("/api/rides/me/active").header("Authorization", "Bearer " + courierToken))
                .andExpect(status().isOk()).andExpect(jsonPath("$.batteryStatus").value("UNAVAILABLE"))
                .andExpect(jsonPath("$.batteryAlert").doesNotExist())
                .andExpect(jsonPath("$.batteryPercent").doesNotExist());
    }

    @Test
    @Transactional
    void mqttReadingUpdatesActiveRideAndOlderReadingDoesNotReplaceIt() throws Exception {
        Instant now = Instant.now();
        Hub hub = hubs.saveAndFlush(new Hub("telemetry-hub", "Telemetry Hub", BigDecimal.ZERO, BigDecimal.ZERO, 3));
        Bicycle bike = new Bicycle("telemetry-bike", hub);
        bike.setStatus(BicycleStatus.EM_USO);
        bicycles.saveAndFlush(bike);
        Usage ride = rides.saveAndFlush(new Usage(courier, now.minusSeconds(120), java.time.Duration.ofHours(10)));
        periods.saveAndFlush(new UsagePeriod(ride, bike, null, hub, now.minusSeconds(120)));
        telemetry.record(new TelemetryReading("telemetry-bike", new BigDecimal("15.5"), now));
        telemetry.record(new TelemetryReading("telemetry-bike", new BigDecimal("90"), now.minusSeconds(1)));
        mvc.perform(get("/api/rides/me/active").header("Authorization", "Bearer " + courierToken))
                .andExpect(status().isOk()).andExpect(jsonPath("$.batteryPercent").value(15.5))
                .andExpect(jsonPath("$.batteryStatus").value("FRESH"))
                .andExpect(jsonPath("$.batteryAlert").value("NORMAL"));
    }


    @Test
    @Transactional
    void replayAfterAnotherReadingCannotOverrideBatteryEvenWithANewerTimestamp() {
        Hub hub = hubs.saveAndFlush(new Hub("hub-114", "Forum", BigDecimal.ZERO, BigDecimal.ZERO, 3));
        Bicycle bike = bicycles.saveAndFlush(new Bicycle("bike-114", hub));
        Instant now = Instant.now();
        var first = new TelemetryReading("bike-114", BigDecimal.TEN, now.minusSeconds(2));
        var second = new TelemetryReading("bike-114", new BigDecimal("5"), now.minusSeconds(1));
        var replay = new TelemetryReading("bike-114", BigDecimal.TEN, now, first.messageId());
        assertThat(telemetry.record(first)).isTrue();
        assertThat(telemetry.record(second)).isTrue();
        assertThat(telemetry.record(replay)).isFalse();
        assertThat(bike.batteryAlert()).isEqualTo(BatteryAlert.CRITICAL);
        assertThat(bike.getBatteryUpdatedAt()).isEqualTo(second.timestamp());
        bike.setBatteryPercent(BigDecimal.valueOf(90));
        assertThat(bike.batteryAlert()).isEqualTo(BatteryAlert.NORMAL);
    }

    @Test
    @Transactional
    void legacyBatteryWithoutStoredAlertUsesItsPersistedCharge() {
        Hub hub = hubs.saveAndFlush(new Hub("legacy-hub", "Forum", BigDecimal.ZERO, BigDecimal.ZERO, 3));
        Bicycle bike = bicycles.saveAndFlush(new Bicycle("legacy-bike", hub));
        entityManager.createNativeQuery("update bicycle set battery_percent = 5 where id = ?1")
                .setParameter(1, bike.getId()).executeUpdate();
        entityManager.clear();
        assertThat(bicycles.findByFleetId("legacy-bike").orElseThrow().batteryAlert())
                .isEqualTo(BatteryAlert.CRITICAL);
    }

    @Test
    void lockWithoutActiveRideReturns404AndCriticalBatteryUnlockReturns409() throws Exception {
        try {
            mvc.perform(post("/api/rides/me/lock").header("Authorization", "Bearer " + courierToken))
                    .andExpect(status().isNotFound());

            Hub hub = hubs.saveAndFlush(new Hub("lock-hub", "Lock Hub", BigDecimal.ZERO, BigDecimal.ZERO, 3));
            Bicycle bike = new Bicycle("lock-bike", hub);
            bike.setStatus(BicycleStatus.EM_USO);
            bike.setLockState(Bicycle.LockState.LOCKED);
            bike.setBatteryPercent(new BigDecimal("5.00"));
            bicycles.saveAndFlush(bike);
            Usage ride = rides.saveAndFlush(new Usage(courier, Instant.now(), java.time.Duration.ofHours(10)));
            periods.saveAndFlush(new UsagePeriod(ride, bike, null, hub, Instant.now()));

            mvc.perform(get("/api/rides/me/active").header("Authorization", "Bearer " + courierToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.lockState").value("LOCKED"));

            mvc.perform(post("/api/rides/me/unlock").header("Authorization", "Bearer " + courierToken))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("CRITICAL_BATTERY"));
        } finally {
            periods.deleteAllInBatch();
            rides.deleteAllInBatch();
            bicycles.deleteAllInBatch();
            hubs.deleteAllInBatch();
            users.deleteAllInBatch();
        }
    }
}
