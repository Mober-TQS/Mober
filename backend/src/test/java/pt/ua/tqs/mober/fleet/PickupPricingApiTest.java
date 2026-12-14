package pt.ua.tqs.mober.fleet;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.jayway.jsonpath.JsonPath;

import pt.ua.tqs.mober.pricing.Pricing;
import pt.ua.tqs.mober.pricing.PricingService;
import pt.ua.tqs.mober.user.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Os valores aceites no pedido de levantamento (ou na reserva) valem até ao fim da viagem (BR-ADM04-03 e 06).
 * Sem transação de teste, como na aplicação: o levantamento usa várias transações. A leitura é feita nas tabelas.
 */
@SpringBootTest(properties = {"spring.datasource.url=jdbc:h2:mem:pickuppricing;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver", "spring.jpa.hibernate.ddl-auto=create-drop",
        "mober.pickup.recovery-initial-delay-ms=3600000"})
@AutoConfigureMockMvc
class PickupPricingApiTest {

    /** Dois conjuntos de tarifas, ambos diferentes dos iniciais (10,00 e 0,07): os dois valores mudam sempre. */
    private static final String DEPOSIT_A = "12.50";
    private static final String PRICE_A = "0.095";
    private static final String DEPOSIT_B = "15.00";
    private static final String PRICE_B = "0.120";

    private static final MqttUnlockAdapter.Result UNLOCKED =
            new MqttUnlockAdapter.Result(MqttUnlockAdapter.Status.COMPLETED, null);

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired JwtEncoder encoder;
    @Autowired UserRepository users;
    @Autowired HubRepository hubs;
    @Autowired BicycleRepository bicycles;
    @Autowired PricingService pricing;
    @Autowired ReservationExpiration expiration;
    @Autowired SimulatedDepositService depositService;
    @MockitoBean MqttUnlockAdapter mqtt;

    private User courier;
    private String token;
    private String bikeId;
    private String hubId;

    @BeforeEach
    void setUp() {
        jdbc.update("delete from pricing_change");
        depositService.reset();
        String suffix = UUID.randomUUID().toString();
        courier = users.saveAndFlush(new User("Courier", "p-" + suffix + "@example.org", "hash", Role.COURIER));
        token = encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(),
                JwtClaimsSet.builder().subject(courier.getId().toString()).expiresAt(Instant.now().plusSeconds(600))
                        .build())).getTokenValue();
        hubId = "hub-" + suffix;
        Hub hub = hubs.saveAndFlush(new Hub(hubId, "Tarifas " + suffix, BigDecimal.ZERO, BigDecimal.ZERO, 5));
        bikeId = "bike-" + suffix;
        Bicycle bike = new Bicycle(bikeId, hub);
        bike.setBatteryPercent(new BigDecimal("90"));
        bicycles.saveAndFlush(bike);
        when(mqtt.unlock(anyString(), any(UUID.class), any(Instant.class))).thenReturn(UNLOCKED);
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("delete from pricing_change");
        depositService.reset();
    }

    @Test
    void acceptsTheCurrentValuesAndAppliesThemToTheRide() throws Exception {
        change(DEPOSIT_A, PRICE_A);
        UUID requestId = UUID.randomUUID();

        start(requestId, DEPOSIT_A, PRICE_A).andExpect(status().isOk()).andExpect(jsonPath("$.outcome").value("STARTED"));

        assertOnlyDeposit(DEPOSIT_A, requestId.toString());
        assertAttempt(requestId, DEPOSIT_A, PRICE_A);
        assertRidePrice(PRICE_A);
        send(get("/api/rides/me/active")).andExpect(jsonPath("$.pricePerKm").value(0.095))
                .andExpect(jsonPath("$.depositAmount").value(12.5));
    }

    @Test
    void refusesStaleValuesWithoutHoldingTheBicycleOrCreatingAnything() throws Exception {
        change(DEPOSIT_A, PRICE_A);
        UUID requestId = UUID.randomUUID();

        start(requestId, "10.00", "0.07").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PRICE_CHANGED"));

        assertThat(count("pickup_attempt")).isZero();
        assertThat(count("deposit_authorization")).isZero();
        assertThat(count("payment")).isZero();
        assertThat(jdbc.queryForObject("select status from bicycle where fleet_id = ?", String.class, bikeId))
                .isEqualTo("DISPONIVEL");
        // A mesma referência serve para aceitar os valores novos: a bicicleta não ficou presa
        start(requestId, DEPOSIT_A, PRICE_A).andExpect(status().isOk()).andExpect(jsonPath("$.outcome").value("STARTED"));
    }

    @Test
    void refusesWhenOnlyOneOfTheValuesIsStale() throws Exception {
        change(DEPOSIT_A, PRICE_A);

        start(UUID.randomUUID(), DEPOSIT_A, "0.07").andExpect(status().isConflict());
        start(UUID.randomUUID(), "10.00", PRICE_A).andExpect(status().isConflict());

        assertThat(count("pickup_attempt")).isZero();
    }

    @Test
    void rejectsValuesThatAreNotPositive() throws Exception {
        start(UUID.randomUUID(), "0", "0.07").andExpect(status().isBadRequest());
        start(UUID.randomUUID(), "10.00", "-0.07").andExpect(status().isBadRequest());
        assertThat(count("pickup_attempt")).isZero();
    }

    @Test
    void repeatingAnAcceptedRequestAfterTheChangeIsNeverRefused() throws Exception {
        change(DEPOSIT_A, PRICE_A);
        UUID requestId = UUID.randomUUID();
        start(requestId, DEPOSIT_A, PRICE_A).andExpect(status().isOk());

        change(DEPOSIT_B, PRICE_B);

        start(requestId, DEPOSIT_A, PRICE_A).andExpect(status().isOk()).andExpect(jsonPath("$.outcome").value("STARTED"));
        assertOnlyDeposit(DEPOSIT_A, requestId.toString());
        assertRidePrice(PRICE_A);
    }

    @Test
    void aChangeBetweenTheRequestAndTheAuthorizationKeepsTheRequestedValues() throws Exception {
        change(DEPOSIT_A, PRICE_A);
        UUID requestId = UUID.randomUUID();
        // A autorização falha depois de o pedido ficar gravado, como numa interrupção entre as duas transações
        depositService.setFailAuthorizations(true);
        assertThatThrownBy(() -> start(requestId, DEPOSIT_A, PRICE_A)).hasRootCauseInstanceOf(IllegalStateException.class);
        assertThat(count("deposit_authorization")).isZero();

        change(DEPOSIT_B, PRICE_B);
        depositService.reset();

        start(requestId, DEPOSIT_A, PRICE_A).andExpect(status().isOk()).andExpect(jsonPath("$.outcome").value("STARTED"));
        assertOnlyDeposit(DEPOSIT_A, requestId.toString());
        assertRidePrice(PRICE_A);
    }

    @Test
    void aChangeBetweenTheAuthorizationAndTheCompletionKeepsTheRequestedValues() throws Exception {
        change(DEPOSIT_A, PRICE_A);
        UUID requestId = UUID.randomUUID();
        // A tarifa muda enquanto a bicicleta responde: a caução já está autorizada e a viagem ainda não começou
        when(mqtt.unlock(eq(bikeId), any(UUID.class), any(Instant.class))).thenAnswer(call -> {
            assertOnlyDeposit(DEPOSIT_A, requestId.toString());
            change(DEPOSIT_B, PRICE_B);
            return UNLOCKED;
        });

        start(requestId, DEPOSIT_A, PRICE_A).andExpect(status().isOk()).andExpect(jsonPath("$.outcome").value("STARTED"));

        assertOnlyDeposit(DEPOSIT_A, requestId.toString());
        assertRidePrice(PRICE_A);
        send(get("/api/rides/me/active")).andExpect(jsonPath("$.pricePerKm").value(0.095));
    }

    @Test
    void theReservedPickupKeepsTheValuesOfTheReservation() throws Exception {
        change(DEPOSIT_A, PRICE_A);
        String depositKey = reserve();
        change(DEPOSIT_B, PRICE_B);

        send(post("/api/rides")).andExpect(status().isCreated());

        assertOnlyDeposit(DEPOSIT_A, depositKey);
        assertRideDepositKey(depositKey);
        assertRidePrice(PRICE_A);
        assertThat(jdbc.queryForObject("select deposit_amount from pickup_attempt where user_id = ?",
                BigDecimal.class, courier.getId())).isEqualByComparingTo(DEPOSIT_A);
    }

    @Test
    void theDirectPickupOfAReservedBicycleKeepsTheValuesOfTheReservation() throws Exception {
        change(DEPOSIT_A, PRICE_A);
        String depositKey = reserve();
        change(DEPOSIT_B, PRICE_B);
        UUID requestId = UUID.randomUUID();

        // Os valores esperados não contam: o estafeta já os aceitou ao reservar
        start(requestId, DEPOSIT_A, PRICE_A).andExpect(status().isOk()).andExpect(jsonPath("$.outcome").value("STARTED"));

        assertOnlyDeposit(DEPOSIT_A, depositKey);
        assertAttempt(requestId, DEPOSIT_A, PRICE_A);
        assertRideDepositKey(depositKey);
        assertRidePrice(PRICE_A);
    }

    @Test
    void aRetryAfterARefusedUnlockStillUsesTheReservation() throws Exception {
        change(DEPOSIT_A, PRICE_A);
        String depositKey = reserve();
        when(mqtt.unlock(eq(bikeId), any(UUID.class), any(Instant.class)))
                .thenReturn(new MqttUnlockAdapter.Result(MqttUnlockAdapter.Status.REJECTED, "FAULT"))
                .thenReturn(UNLOCKED);
        start(UUID.randomUUID(), null, null).andExpect(jsonPath("$.outcome").value("REJECTED"));
        change(DEPOSIT_B, PRICE_B);
        UUID retry = UUID.randomUUID();

        start(retry, null, null).andExpect(jsonPath("$.outcome").value("STARTED"));

        assertOnlyDeposit(DEPOSIT_A, depositKey);
        assertAttempt(retry, DEPOSIT_A, PRICE_A);
        assertRidePrice(PRICE_A);
    }

    @Test
    void afterTheReservationExpiresTheNewValuesApply() throws Exception {
        change(DEPOSIT_A, PRICE_A);
        String expiredKey = reserve();
        change(DEPOSIT_B, PRICE_B);
        expireReservation();

        String newKey = reserve();

        assertThat(deposit(newKey)).containsEntry("STATUS", "AUTHORIZED");
        assertThat((BigDecimal) deposit(newKey).get("AMOUNT")).isEqualByComparingTo(DEPOSIT_B);
        assertThat(deposit(expiredKey)).containsEntry("STATUS", "RELEASED");
        assertThat(jdbc.queryForObject("select price_per_km from reservation where active_user_id = ?",
                BigDecimal.class, courier.getId())).isEqualByComparingTo(PRICE_B);
    }

    @Test
    void afterTheReservationExpiresADirectPickupUsesTheNewValues() throws Exception {
        change(DEPOSIT_A, PRICE_A);
        reserve();
        change(DEPOSIT_B, PRICE_B);
        expireReservation();
        UUID requestId = UUID.randomUUID();

        start(requestId, DEPOSIT_A, PRICE_A).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PRICE_CHANGED"));
        start(requestId, DEPOSIT_B, PRICE_B).andExpect(status().isOk()).andExpect(jsonPath("$.outcome").value("STARTED"));

        assertThat((BigDecimal) deposit(requestId.toString()).get("AMOUNT")).isEqualByComparingTo(DEPOSIT_B);
        assertRideDepositKey(requestId.toString());
        assertRidePrice(PRICE_B);
    }

    /** Reserva anterior à SCRUM-112: tem preço, mas não tem caução autorizada. */
    @Test
    void aReservationWithoutDepositAuthorizesTheCurrentDepositAndKeepsItsPrice() throws Exception {
        change(DEPOSIT_A, PRICE_A);
        reserve();
        jdbc.update("update reservation set deposit_operation_key = null where active_user_id = ?", courier.getId());
        jdbc.update("delete from deposit_authorization where user_id = ?", courier.getId());
        change(DEPOSIT_B, PRICE_B);

        send(post("/api/rides")).andExpect(status().isCreated());

        assertThat(jdbc.queryForList("select amount from deposit_authorization where user_id = ?", BigDecimal.class,
                courier.getId())).singleElement().satisfies(amount -> assertThat(amount).isEqualByComparingTo(DEPOSIT_B));
        assertRidePrice(PRICE_A);
    }

    @Test
    void theReturnChargesThreeDecimalPricesRoundingOnlyTheTotal() throws Exception {
        change(DEPOSIT_A, PRICE_A);
        start(UUID.randomUUID(), DEPOSIT_A, PRICE_A).andExpect(jsonPath("$.outcome").value("STARTED"));
        change(DEPOSIT_B, PRICE_B);
        // 60,5555 km a 0,095 = 5,7527725; a 0,10 daria 6,06 e a 0,12 daria 7,27
        jdbc.update("update usage_period set distance_km = 60.5555 where active_usage_id = "
                + "(select id from usage where active_user_id = ?)", courier.getId());

        send(post("/api/rides/me/return").contentType(MediaType.APPLICATION_JSON)
                .content("{\"hubId\":\"%s\"}".formatted(hubId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pricePerKm").value(0.095))
                .andExpect(jsonPath("$.totalCost").value(5.75))
                .andExpect(jsonPath("$.chargedAmount").value(5.75));
    }

    @Test
    void theReturnDoesNotRoundTheDistanceBeforeApplyingThePrice() throws Exception {
        change(DEPOSIT_A, PRICE_A);
        start(UUID.randomUUID(), DEPOSIT_A, PRICE_A).andExpect(jsonPath("$.outcome").value("STARTED"));
        // 10,0549 km a 0,095 = 0,9552 (0,96); com a distância arredondada antes (10,05 km) daria 0,95
        jdbc.update("update usage_period set distance_km = 10.0549 where active_usage_id = "
                + "(select id from usage where active_user_id = ?)", courier.getId());

        send(post("/api/rides/me/return").contentType(MediaType.APPLICATION_JSON)
                .content("{\"hubId\":\"%s\"}".formatted(hubId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalCost").value(0.96))
                .andExpect(jsonPath("$.chargedAmount").value(0.96));
    }

    private void change(String depositAmount, String pricePerKm) {
        pricing.update(new Pricing(new BigDecimal(depositAmount), new BigDecimal(pricePerKm)), 1L);
    }

    private ResultActions send(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.header("Authorization", "Bearer " + token));
    }

    private ResultActions start(UUID requestId, String depositAmount, String pricePerKm) throws Exception {
        String expected = depositAmount == null ? ""
                : ",\"expectedDepositAmount\":%s,\"expectedPricePerKm\":%s".formatted(depositAmount, pricePerKm);
        return send(post("/api/rides/pickups").contentType(MediaType.APPLICATION_JSON)
                .content("{\"requestId\":\"%s\",\"bicycleFleetId\":\"%s\"%s}".formatted(requestId, bikeId, expected)));
    }

    /** Devolve a chave da caução autorizada na reserva. */
    private String reserve() throws Exception {
        String body = send(post("/api/reservations").contentType(MediaType.APPLICATION_JSON)
                .content("{\"bicycleFleetId\":\"%s\"}".formatted(bikeId)))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        Number id = JsonPath.read(body, "$.id");
        return jdbc.queryForObject("select deposit_operation_key from reservation where id = ?", String.class,
                id.longValue());
    }

    private void expireReservation() {
        jdbc.update("update reservation set expires_at = ? where active_user_id = ?",
                Timestamp.from(Instant.now().minusSeconds(1)), courier.getId());
        expiration.expireDue();
    }

    private Map<String, Object> deposit(String operationKey) {
        return jdbc.queryForMap("select * from deposit_authorization where operation_key = ?", operationKey);
    }

    /** Procurada pelo utilizador: tem de ser a única, com a chave e o montante indicados. */
    private void assertOnlyDeposit(String amount, String operationKey) {
        List<Map<String, Object>> found = jdbc.queryForList(
                "select * from deposit_authorization where user_id = ?", courier.getId());
        assertThat(found).singleElement().satisfies(row -> {
            assertThat(row).containsEntry("OPERATION_KEY", operationKey).containsEntry("STATUS", "AUTHORIZED");
            assertThat((BigDecimal) row.get("AMOUNT")).isEqualByComparingTo(amount);
        });
    }

    private void assertAttempt(UUID requestId, String depositAmount, String pricePerKm) {
        Map<String, Object> attempt = jdbc.queryForMap("select * from pickup_attempt where request_key = ?",
                requestId.toString());
        assertThat((BigDecimal) attempt.get("DEPOSIT_AMOUNT")).isEqualByComparingTo(depositAmount);
        assertThat((BigDecimal) attempt.get("PRICE_PER_KM")).isEqualByComparingTo(pricePerKm);
    }

    private void assertRidePrice(String pricePerKm) {
        assertThat(jdbc.queryForObject("select price_per_km from usage where active_user_id = ?", BigDecimal.class,
                courier.getId())).isEqualByComparingTo(pricePerKm);
    }

    private void assertRideDepositKey(String operationKey) {
        assertThat(jdbc.queryForObject("select deposit_operation_key from usage where active_user_id = ?",
                String.class, courier.getId())).isEqualTo(operationKey);
    }

    private int count(String table) {
        return jdbc.queryForObject("select count(*) from " + table + " where user_id = ?", Integer.class,
                courier.getId());
    }
}
