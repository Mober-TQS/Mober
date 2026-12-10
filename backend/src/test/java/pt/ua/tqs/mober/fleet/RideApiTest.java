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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {"spring.datasource.url=jdbc:h2:mem:rideapi;DB_CLOSE_DELAY=-1", "spring.datasource.driver-class-name=org.h2.Driver", "spring.jpa.hibernate.ddl-auto=create-drop", "mober.telemetry.enabled=false"})
@AutoConfigureMockMvc
@Transactional
class RideApiTest {
    @Autowired MockMvc mvc;
    @Autowired UserRepository users;
    @Autowired HubRepository hubs;
    @Autowired BicycleRepository bicycles;
    @Autowired UsageRepository rides;
    @Autowired UsagePeriodRepository periods;
    @Autowired JwtEncoder encoder;
    @Autowired MqttBatteryTelemetry telemetry;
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
    void returnsActiveRideWithoutBicycleBetweenPeriods() throws Exception {
        rides.saveAndFlush(new Usage(courier, Instant.now(), java.time.Duration.ofHours(10)));
        mvc.perform(get("/api/rides/me/active").header("Authorization", "Bearer " + courierToken))
                .andExpect(status().isOk()).andExpect(jsonPath("$.bicycleFleetId").doesNotExist());
    }

    @Test
    void requiresCourierAuthentication() throws Exception {
        mvc.perform(get("/api/rides/me/active")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/rides/me/active").header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isForbidden());
    }
    @Test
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
                .andExpect(status().isOk()).andExpect(jsonPath("$.batteryStatus").value("FRESH"));
        bike.setBatteryUpdatedAt(now.minusSeconds(60));
        bicycles.saveAndFlush(bike);
        mvc.perform(get("/api/rides/me/active").header("Authorization", "Bearer " + courierToken))
                .andExpect(status().isOk()).andExpect(jsonPath("$.batteryStatus").value("STALE"))
                .andExpect(jsonPath("$.batteryPercent").value(45));
        bike.setBatteryUpdatedAt(now.minusSeconds(121));
        bicycles.saveAndFlush(bike);
        mvc.perform(get("/api/rides/me/active").header("Authorization", "Bearer " + courierToken))
                .andExpect(status().isOk()).andExpect(jsonPath("$.batteryStatus").value("UNAVAILABLE"))
                .andExpect(jsonPath("$.batteryPercent").doesNotExist());
    }

    @Test
    void mqttReadingUpdatesActiveRideAndOlderReadingDoesNotReplaceIt() throws Exception {
        Instant now = Instant.now();
        Hub hub = hubs.saveAndFlush(new Hub("telemetry-hub", "Telemetry Hub", BigDecimal.ZERO, BigDecimal.ZERO, 3));
        Bicycle bike = new Bicycle("telemetry-bike", hub);
        bike.setStatus(BicycleStatus.EM_USO);
        bicycles.saveAndFlush(bike);
        Usage ride = rides.saveAndFlush(new Usage(courier, now.minusSeconds(120), java.time.Duration.ofHours(10)));
        periods.saveAndFlush(new UsagePeriod(ride, bike, null, hub, now.minusSeconds(120)));
        String payload = """
                {"schemaVersion":"1.0.0","messageId":"7d9f2c4e-3b1a-4e55-9a60-0c1f8f6b1a01",
                "type":"telemetry","timestamp":"%s","fleetId":"mober-fleet-01",
                "vehicleId":"telemetry-bike","data":{"batteryPercent":15.5}}
                """.formatted(now);
        telemetry.receive("fleet/mober-fleet-01/vehicles/telemetry-bike/telemetry", payload.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        String older = payload.replace(now.toString(), now.minusSeconds(1).toString()).replace("15.5", "90");
        telemetry.receive("fleet/mober-fleet-01/vehicles/telemetry-bike/telemetry", older.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        mvc.perform(get("/api/rides/me/active").header("Authorization", "Bearer " + courierToken))
                .andExpect(status().isOk()).andExpect(jsonPath("$.batteryPercent").value(15.5))
                .andExpect(jsonPath("$.batteryStatus").value("FRESH"));
    }

}
