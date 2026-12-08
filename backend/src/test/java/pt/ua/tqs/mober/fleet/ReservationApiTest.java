package pt.ua.tqs.mober.fleet;

import java.math.BigDecimal;
import java.time.Instant;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import pt.ua.tqs.mober.user.*;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {"spring.datasource.url=jdbc:h2:mem:reservationapi;DB_CLOSE_DELAY=-1", "spring.datasource.driver-class-name=org.h2.Driver", "spring.jpa.hibernate.ddl-auto=create-drop"})
@AutoConfigureMockMvc
@Transactional
class ReservationApiTest {
    @Autowired MockMvc mvc;
    @Autowired UserRepository users;
    @Autowired HubRepository hubs;
    @Autowired BicycleRepository bicycles;
    @Autowired JwtEncoder encoder;
    String courier;
    String admin;

    String token(User user) {
        var claims = JwtClaimsSet.builder().subject(user.getId().toString()).issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(600)).build();
        return encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims)).getTokenValue();
    }

    @BeforeEach
    void setup() {
        courier = token(users.saveAndFlush(new User("Courier", "courier-api@example.org", "hash", Role.COURIER)));
        admin = token(users.saveAndFlush(new User("Admin", "admin-api@example.org", "hash", Role.ADMIN)));
        Hub hub = hubs.saveAndFlush(new Hub("central-api", "Central API", new BigDecimal("40"), new BigDecimal("-8"), 4));
        Bicycle bike = new Bicycle("api-bike", hub);
        bike.setBatteryPercent(new BigDecimal("75"));
        bicycles.saveAndFlush(bike);
    }

    @Test
    void exposesCreationAndOwnActiveReservationWithConflicts() throws Exception {
        mvc.perform(get("/api/reservations/me/active").header("Authorization", "Bearer " + courier)).andExpect(status().isNoContent());
        mvc.perform(post("/api/reservations").header("Authorization", "Bearer " + courier)
                .contentType(MediaType.APPLICATION_JSON).content("{\"bicycleFleetId\":\"api-bike\"}"))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.status").value("ATIVA"))
                .andExpect(jsonPath("$.hub.identifier").value("central-api"));
        mvc.perform(get("/api/reservations/me/active").header("Authorization", "Bearer " + courier))
                .andExpect(status().isOk()).andExpect(jsonPath("$.bicycleFleetId").value("api-bike"));
        mvc.perform(post("/api/reservations").header("Authorization", "Bearer " + courier)
                .contentType(MediaType.APPLICATION_JSON).content("{\"bicycleFleetId\":\"api-bike\"}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("ACTIVE_RESERVATION_EXISTS"));
    }

    @Test
    void requiresCourierAuthenticationAndValidBody() throws Exception {
        mvc.perform(post("/api/reservations").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/reservations").header("Authorization", "Bearer " + admin)
                .contentType(MediaType.APPLICATION_JSON).content("{}")) .andExpect(status().isForbidden());
        mvc.perform(post("/api/reservations").header("Authorization", "Bearer " + courier)
                .contentType(MediaType.APPLICATION_JSON).content("{}")) .andExpect(status().isBadRequest());
    }
}
