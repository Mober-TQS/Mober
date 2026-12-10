package pt.ua.tqs.mober.fleet;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import pt.ua.tqs.mober.user.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {"spring.datasource.url=jdbc:h2:mem:pickupapi;DB_CLOSE_DELAY=-1", "spring.datasource.driver-class-name=org.h2.Driver", "spring.jpa.hibernate.ddl-auto=create-drop", "mober.pickup.recovery-initial-delay-ms=3600000"})
@AutoConfigureMockMvc
class PickupApiTest {
    @Autowired MockMvc mvc;
    @Autowired UserRepository users;
    @Autowired HubRepository hubs;
    @Autowired BicycleRepository bicycles;
    @Autowired JwtEncoder encoder;
    @MockitoBean MqttUnlockAdapter mqtt;
    String token, otherToken, adminToken, bikeId;
    UUID requestId;

    private String token(User user) {
        var claims = JwtClaimsSet.builder().subject(user.getId().toString()).issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(600)).build();
        return encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims)).getTokenValue();
    }
    @BeforeEach
    void setup() {
        String suffix = UUID.randomUUID().toString();
        token = token(users.saveAndFlush(new User("Courier", "c-" + suffix + "@example.org", "hash", Role.COURIER)));
        otherToken = token(users.saveAndFlush(new User("Other", "o-" + suffix + "@example.org", "hash", Role.COURIER)));
        adminToken = token(users.saveAndFlush(new User("Admin", "a-" + suffix + "@example.org", "hash", Role.ADMIN)));
        Hub hub = hubs.saveAndFlush(new Hub("hub-" + suffix, "Pickup " + suffix, BigDecimal.ZERO, BigDecimal.ZERO, 3));
        bikeId = "bike-" + suffix;
        Bicycle bike = new Bicycle(bikeId, hub);
        bike.setBatteryPercent(new BigDecimal("80"));
        bicycles.saveAndFlush(bike);
        requestId = UUID.randomUUID();
    }
    private String body(UUID id, String bike) {
        return "{\"requestId\":\"" + id + "\",\"bicycleFleetId\":\"" + bike + "\"}";
    }
    @Test
    void successfulRequestIsIdempotentAndPrivate() throws Exception {
        when(mqtt.unlock(eq(bikeId), any(UUID.class), any(Instant.class))).thenReturn(new MqttUnlockAdapter.Result(MqttUnlockAdapter.Status.COMPLETED, null));
        for (int i = 0; i < 2; i++) {
            mvc.perform(post("/api/rides/pickups").header("Authorization", "Bearer " + token)
                    .contentType(MediaType.APPLICATION_JSON).content(body(requestId, bikeId)))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.outcome").value("STARTED"));
        }
        verify(mqtt, times(1)).unlock(eq(bikeId), any(UUID.class), any(Instant.class));
        mvc.perform(get("/api/rides/pickups/" + requestId).header("Authorization", "Bearer " + otherToken)).andExpect(status().isNotFound());
        mvc.perform(post("/api/rides/pickups").header("Authorization", "Bearer " + otherToken)
                .contentType(MediaType.APPLICATION_JSON).content(body(requestId, bikeId))).andExpect(status().isConflict());
        mvc.perform(get("/api/rides/me/active").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.bicycleFleetId").value(bikeId));
    }
    @Test
    void mqttPickupCanBeReportedAsFaultBySameCourier() throws Exception {
        when(mqtt.unlock(eq(bikeId), any(UUID.class), any(Instant.class)))
                .thenReturn(new MqttUnlockAdapter.Result(MqttUnlockAdapter.Status.COMPLETED, null));
        mvc.perform(post("/api/rides/pickups").header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON).content(body(requestId, bikeId)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.outcome").value("STARTED"));
        mvc.perform(post("/api/fault-reports").header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON).content("{\"description\":\"Travão avariado\"}"))
                .andExpect(status().isCreated());
        mvc.perform(get("/api/rides/me/active").header("Authorization", "Bearer " + token))
                .andExpect(status().isNoContent());
        org.assertj.core.api.Assertions.assertThat(bicycles.findByFleetId(bikeId).orElseThrow().getStatus())
                .isEqualTo(BicycleStatus.SUSPEITA_AVARIA);
    }
    @Test
    void uncertainOutcomeStaysPendingAndRepeatedPostDoesNotResend() throws Exception {
        when(mqtt.unlock(eq(bikeId), any(UUID.class), any(Instant.class))).thenReturn(new MqttUnlockAdapter.Result(MqttUnlockAdapter.Status.UNKNOWN, "TIMEOUT"));
        for (int i = 0; i < 2; i++) {
            mvc.perform(post("/api/rides/pickups").header("Authorization", "Bearer " + token)
                    .contentType(MediaType.APPLICATION_JSON).content(body(requestId, bikeId)))
                    .andExpect(status().isAccepted()).andExpect(jsonPath("$.outcome").value("PENDING"));
        }
        mvc.perform(get("/api/rides/pickups/" + requestId).header("Authorization", "Bearer " + token)).andExpect(status().isAccepted());
        verify(mqtt, times(1)).unlock(eq(bikeId), any(UUID.class), any(Instant.class));
        mvc.perform(post("/api/rides/pickups").header("Authorization", "Bearer " + otherToken)
                .contentType(MediaType.APPLICATION_JSON).content(body(UUID.randomUUID(), bikeId))).andExpect(status().isConflict());
    }
    @Test
    void refusalIsReportedAfterCompensation() throws Exception {
        when(mqtt.unlock(eq(bikeId), any(UUID.class), any(Instant.class))).thenReturn(new MqttUnlockAdapter.Result(MqttUnlockAdapter.Status.REJECTED, "FAULT"));
        mvc.perform(post("/api/rides/pickups").header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON).content(body(requestId, bikeId)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.outcome").value("REJECTED"));
        mvc.perform(get("/api/rides/me/active").header("Authorization", "Bearer " + token)).andExpect(status().isNoContent());
    }
    @Test
    void enforcesAuthenticationAndValidatesInput() throws Exception {
        mvc.perform(post("/api/rides/pickups").contentType(MediaType.APPLICATION_JSON).content(body(requestId, bikeId))).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/rides/pickups").header("Authorization", "Bearer " + adminToken)
                .contentType(MediaType.APPLICATION_JSON).content(body(requestId, bikeId))).andExpect(status().isForbidden());
        mvc.perform(post("/api/rides/pickups").header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isBadRequest());
        mvc.perform(post("/api/rides/pickups").header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON).content(body(UUID.randomUUID(), "nao-existe"))).andExpect(status().isNotFound());
        mvc.perform(get("/api/rides/pickups/" + UUID.randomUUID()).header("Authorization", "Bearer " + token)).andExpect(status().isNotFound());
    }
}
