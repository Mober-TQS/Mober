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
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {"spring.datasource.url=jdbc:h2:mem:pickupapi;DB_CLOSE_DELAY=-1", "spring.datasource.driver-class-name=org.h2.Driver", "spring.jpa.hibernate.ddl-auto=create-drop", "mober.pickup.recovery-initial-delay-ms=3600000", "mober.pickup.max-unlock-attempts=1"})
@AutoConfigureMockMvc
class PickupApiTest {
    @Autowired MockMvc mvc;
    @Autowired PickupRecovery recovery;
    @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired HubRepository hubs;
    @Autowired BicycleRepository bicycles;
    @Autowired JwtEncoder encoder;
    @Autowired ReservationRepository reservations;
    @Autowired DepositAuthorizationRepository deposits;
    @MockitoBean MqttUnlockAdapter mqtt;
    String token, otherToken, adminToken, bikeId;
    User courier;
    Hub hub;
    UUID requestId;

    private String token(User user) {
        var claims = JwtClaimsSet.builder().subject(user.getId().toString()).issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(600)).build();
        return encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims)).getTokenValue();
    }
    @BeforeEach
    void setup() {
        String suffix = UUID.randomUUID().toString();
        courier = users.saveAndFlush(new User("Courier", "c-" + suffix + "@example.org", "hash", Role.COURIER));
        token = token(courier);
        otherToken = token(users.saveAndFlush(new User("Other", "o-" + suffix + "@example.org", "hash", Role.COURIER)));
        adminToken = token(users.saveAndFlush(new User("Admin", "a-" + suffix + "@example.org", "hash", Role.ADMIN)));
        hub = hubs.saveAndFlush(new Hub("hub-" + suffix, "Pickup " + suffix, BigDecimal.ZERO, BigDecimal.ZERO, 3));
        bikeId = "bike-" + suffix;
        Bicycle bike = new Bicycle(bikeId, hub);
        bike.setBatteryPercent(new BigDecimal("80"));
        bicycles.saveAndFlush(bike);
        requestId = UUID.randomUUID();
    }
    private String body(UUID id, String bike) {
        return "{\"requestId\":\"" + id + "\",\"bicycleFleetId\":\"" + bike + "\"}";
    }
    /** Uma reserva de há uma hora, com caução autorizada, que o job ainda não expirou. */
    private Reservation expiredReservation(String fleetId) {
        Bicycle bike = bicycles.findByFleetId(fleetId).orElseThrow();
        bike.setStatus(BicycleStatus.RESERVADA);
        bicycles.saveAndFlush(bike);
        String depositKey = "deposit-" + UUID.randomUUID();
        deposits.saveAndFlush(new DepositAuthorization(depositKey, courier, new BigDecimal("10.00"),
                Instant.now().minusSeconds(3600)));
        Reservation reservation = new Reservation(courier, bike, Instant.now().minusSeconds(3600), new BigDecimal("0.07"));
        reservation.setDepositOperationKey(depositKey);
        return reservations.saveAndFlush(reservation);
    }

    @Test
    void anExpiredReservationIsReportedWithItsCodeAndReleasesTheDeposit() throws Exception {
        Reservation reservation = expiredReservation(bikeId);

        mvc.perform(post("/api/rides/pickups").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON).content(body(requestId, bikeId)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("RESERVATION_EXPIRED"))
                .andExpect(jsonPath("$.detail").value("A tua reserva expirou. Faz uma nova."));

        assertThat(reservations.findById(reservation.getId()).orElseThrow().getStatus()).isEqualTo(Reservation.Status.EXPIRADA);
        assertThat(bicycles.findByFleetId(bikeId).orElseThrow().getStatus()).isEqualTo(BicycleStatus.DISPONIVEL);
        assertThat(deposits.findReadOnlyByOperationKey(reservation.getDepositOperationKey()).orElseThrow().getStatus())
                .isEqualTo(DepositAuthorization.Status.RELEASED);
        verifyNoInteractions(mqtt);
    }

    @Test
    void anExpiredReservationOfAnotherBicycleDoesNotBlockThePickup() throws Exception {
        String reservedId = "bike-reserved-" + UUID.randomUUID();
        Bicycle reservedBike = new Bicycle(reservedId, hub);
        reservedBike.setBatteryPercent(new BigDecimal("80"));
        bicycles.saveAndFlush(reservedBike);
        Reservation reservation = expiredReservation(reservedId);
        when(mqtt.unlock(eq(bikeId), any(UUID.class), any(Instant.class), anyLong()))
                .thenReturn(new MqttUnlockAdapter.Result(MqttUnlockAdapter.Status.COMPLETED, null));

        mvc.perform(post("/api/rides/pickups").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON).content(body(requestId, bikeId)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.outcome").value("STARTED"));

        assertThat(reservations.findById(reservation.getId()).orElseThrow().getStatus()).isEqualTo(Reservation.Status.EXPIRADA);
        assertThat(bicycles.findByFleetId(reservedId).orElseThrow().getStatus()).isEqualTo(BicycleStatus.DISPONIVEL);
        assertThat(deposits.findReadOnlyByOperationKey(reservation.getDepositOperationKey()).orElseThrow().getStatus())
                .isEqualTo(DepositAuthorization.Status.RELEASED);
    }

    @Test
    void successfulRequestIsIdempotentAndPrivate() throws Exception {
        when(mqtt.unlock(eq(bikeId), any(UUID.class), any(Instant.class), org.mockito.ArgumentMatchers.anyLong())).thenReturn(new MqttUnlockAdapter.Result(MqttUnlockAdapter.Status.COMPLETED, null));
        for (int i = 0; i < 2; i++) {
            mvc.perform(post("/api/rides/pickups").header("Authorization", "Bearer " + token)
                    .contentType(MediaType.APPLICATION_JSON).content(body(requestId, bikeId)))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.outcome").value("STARTED"));
        }
        verify(mqtt, times(1)).unlock(eq(bikeId), any(UUID.class), any(Instant.class), org.mockito.ArgumentMatchers.anyLong());
        mvc.perform(get("/api/rides/pickups/" + requestId).header("Authorization", "Bearer " + otherToken)).andExpect(status().isNotFound());
        mvc.perform(post("/api/rides/pickups").header("Authorization", "Bearer " + otherToken)
                .contentType(MediaType.APPLICATION_JSON).content(body(requestId, bikeId))).andExpect(status().isConflict());
        mvc.perform(get("/api/rides/me/active").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.bicycleFleetId").value(bikeId));
    }
    @Test
    void mqttPickupCanBeReportedAsFaultBySameCourier() throws Exception {
        when(mqtt.unlock(eq(bikeId), any(UUID.class), any(Instant.class), org.mockito.ArgumentMatchers.anyLong()))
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
        when(mqtt.unlock(eq(bikeId), any(UUID.class), any(Instant.class), org.mockito.ArgumentMatchers.anyLong())).thenReturn(new MqttUnlockAdapter.Result(MqttUnlockAdapter.Status.UNKNOWN, "TIMEOUT"));
        for (int i = 0; i < 2; i++) {
            mvc.perform(post("/api/rides/pickups").header("Authorization", "Bearer " + token)
                    .contentType(MediaType.APPLICATION_JSON).content(body(requestId, bikeId)))
                    .andExpect(status().isAccepted()).andExpect(jsonPath("$.outcome").value("PENDING"));
        }
        mvc.perform(get("/api/rides/pickups/" + requestId).header("Authorization", "Bearer " + token)).andExpect(status().isAccepted());
        verify(mqtt, times(1)).unlock(eq(bikeId), any(UUID.class), any(Instant.class), org.mockito.ArgumentMatchers.anyLong());
        mvc.perform(post("/api/rides/pickups").header("Authorization", "Bearer " + otherToken)
                .contentType(MediaType.APPLICATION_JSON).content(body(UUID.randomUUID(), bikeId))).andExpect(status().isConflict());
    }
    @Test
    void exhaustedUnlockRequiresStaffConfirmationBeforeReleasingBikeAndDeposit() throws Exception {
        when(mqtt.unlock(eq(bikeId), any(UUID.class), any(Instant.class), org.mockito.ArgumentMatchers.anyLong()))
                .thenReturn(new MqttUnlockAdapter.Result(MqttUnlockAdapter.Status.UNKNOWN, "TIMEOUT"));
        mvc.perform(post("/api/rides/pickups").header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON).content(body(requestId, bikeId)))
                .andExpect(status().isAccepted());
        jdbc.update("update pickup_attempt set command_lease_until = ? where request_key = ?",
                java.sql.Timestamp.from(Instant.now().minusSeconds(1)), requestId.toString());
        recovery.recover();
        recovery.recover();
        assertThat(jdbc.queryForObject("""
                select count(*) from pickup_command c join pickup_attempt a on a.id = c.attempt_id
                where a.request_key = ?
                """, Long.class, requestId.toString())).isEqualTo(1L);

        mvc.perform(get("/api/rides/pickups/" + requestId).header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.outcome").value("MANUAL_REVIEW"));
        String pending = "$[?(@.requestId == '" + requestId + "')]";
        mvc.perform(get("/api/pickup-reviews").header("Authorization", "Bearer " + token)).andExpect(status().isForbidden());
        mvc.perform(get("/api/pickup-reviews").header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath(pending + ".bicycleFleetId").value(bikeId))
                .andExpect(jsonPath(pending + ".hub.identifier").isNotEmpty())
                .andExpect(jsonPath(pending + ".createdAt").isNotEmpty());
        String review = "/api/pickup-reviews/" + requestId + "/confirm-secured";
        mvc.perform(post(review).header("Authorization", "Bearer " + token)).andExpect(status().isForbidden());
        assertThat(bicycles.findByFleetId(bikeId).orElseThrow().hasPendingPickup()).isTrue();
        assertThat(depositStatus()).isEqualTo("AUTHORIZED");

        mvc.perform(post(review).header("Authorization", "Bearer " + adminToken)).andExpect(status().isNoContent());
        mvc.perform(post(review).header("Authorization", "Bearer " + adminToken)).andExpect(status().isNoContent());
        mvc.perform(get("/api/rides/pickups/" + requestId).header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.outcome").value("REJECTED"));
        assertThat(bicycles.findByFleetId(bikeId).orElseThrow().hasPendingPickup()).isFalse();
        assertThat(depositStatus()).isEqualTo("RELEASED");
        mvc.perform(get("/api/pickup-reviews").header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk()).andExpect(jsonPath(pending).isEmpty());
        verify(mqtt, times(1)).unlock(eq(bikeId), any(UUID.class), any(Instant.class), org.mockito.ArgumentMatchers.anyLong());
    }

    private String depositStatus() {
        return jdbc.queryForObject("select status from deposit_authorization where operation_key = ?",
                String.class, requestId.toString());
    }

    @Test
    void reservedPickupReportsPendingInsteadOfStartingBeforeUnlock() throws Exception {
        when(mqtt.unlock(eq(bikeId), any(UUID.class), any(Instant.class), org.mockito.ArgumentMatchers.anyLong()))
                .thenReturn(new MqttUnlockAdapter.Result(MqttUnlockAdapter.Status.UNKNOWN, "TIMEOUT"));
        mvc.perform(post("/api/reservations").header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON).content("{\"bicycleFleetId\":\"%s\"}".formatted(bikeId)))
                .andExpect(status().isCreated());
        mvc.perform(post("/api/rides/pickups").header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON).content(body(requestId, bikeId)))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.outcome").value("PENDING"))
                .andExpect(jsonPath("$.requestId").value(requestId.toString()));
        mvc.perform(get("/api/rides/me/active").header("Authorization", "Bearer " + token))
                .andExpect(status().isNoContent());
        verify(mqtt).unlock(eq(bikeId), any(UUID.class), any(Instant.class), org.mockito.ArgumentMatchers.anyLong());
    }

    @Test
    void refusalIsReportedAfterCompensation() throws Exception {
        when(mqtt.unlock(eq(bikeId), any(UUID.class), any(Instant.class), org.mockito.ArgumentMatchers.anyLong())).thenReturn(new MqttUnlockAdapter.Result(MqttUnlockAdapter.Status.REJECTED, "FAULT"));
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
