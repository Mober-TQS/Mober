package pt.ua.tqs.mober.fleet;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import pt.ua.tqs.mober.user.Role;
import pt.ua.tqs.mober.user.SecurityConfig;
import pt.ua.tqs.mober.user.User;
import pt.ua.tqs.mober.user.UserRepository;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Contrato HTTP dos valores confirmados na reserva (camada web apenas). */
@WebMvcTest(ReservationController.class)
@Import(SecurityConfig.class)
class ReservationControllerTest {

    private static final Long COURIER_ID = 1L;

    @Autowired MockMvc mvc;
    @Autowired JwtEncoder jwtEncoder;
    @MockitoBean ReservationService service;
    @MockitoBean ReservationExpiration expiration;
    @MockitoBean UserRepository users;

    @BeforeEach
    void givenACourier() {
        when(users.findById(COURIER_ID))
                .thenReturn(Optional.of(new User("Conta", "courier@mober.test", "hash", Role.COURIER)));
    }

    @Test
    void passesEachConfirmedValueToItsPlaceAndReturnsTheAcceptedOnes() throws Exception {
        Instant now = Instant.parse("2026-12-14T10:00:00Z");
        when(service.create(COURIER_ID, "bike-1", null, new BigDecimal("12.50"), new BigDecimal("0.095")))
                .thenReturn(new ReservationService.ReservationView(7L, "ATIVA", "bike-1",
                        new ReservationService.HubView("hub", "Hub"), now, now.plusSeconds(1800),
                        new BigDecimal("5.00"), "AUTHORIZED", new BigDecimal("0.095"), new BigDecimal("12.50")));

        reserve("\"expectedPricePerKm\":0.095,\"expectedDepositAmount\":12.50")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.pricePerKm").value(0.095))
                .andExpect(jsonPath("$.depositAmount").value(12.50));

        verify(service).create(COURIER_ID, "bike-1", null, new BigDecimal("12.50"), new BigDecimal("0.095"));
    }

    @ParameterizedTest
    @CsvSource({ "expectedPricePerKm,0", "expectedPricePerKm,-0.07",
            "expectedDepositAmount,0", "expectedDepositAmount,-10" })
    void refusesAConfirmedValueThatIsNotPositive(String field, String value) throws Exception {
        reserve("\"%s\":%s".formatted(field, value)).andExpect(status().isBadRequest());

        verifyNoInteractions(service);
    }

    private ResultActions reserve(String values) throws Exception {
        Instant now = Instant.now();
        String token = jwtEncoder.encode(JwtEncoderParameters.from(
                JwsHeader.with(MacAlgorithm.HS256).build(),
                JwtClaimsSet.builder().subject(COURIER_ID.toString()).issuedAt(now)
                        .expiresAt(now.plusSeconds(300)).build())).getTokenValue();
        return mvc.perform(post("/api/reservations")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"bicycleFleetId\":\"bike-1\",%s}".formatted(values)));
    }
}
