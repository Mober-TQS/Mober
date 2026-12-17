package pt.ua.tqs.mober.bdd;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.jayway.jsonpath.JsonPath;

import io.cucumber.java.pt.Dado;
import io.cucumber.java.pt.Então;
import io.cucumber.java.pt.Quando;
import pt.ua.tqs.mober.fleet.FleetTelemetry;
import pt.ua.tqs.mober.fleet.SimulatedPaymentGateway;
import pt.ua.tqs.mober.fleet.TelemetryReading;
import pt.ua.tqs.mober.user.UserRepository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** Passos da caução na reserva, telemetria de distância, devolução e cobrança (US-EST-03). */
public class PaymentAndReturnSteps {

	@Autowired
	MockMvc mvc;

	@Autowired
	JdbcTemplate jdbc;

	@Autowired
	FleetScenarioContext context;

	@Autowired
	SimulatedPaymentGateway paymentGateway;

	@Autowired
	FleetTelemetry telemetry;

	@Autowired
	UserRepository users;

	@Autowired
	Clock clock;

	/** Cerca de 1 km a cada 2 minutos (~30 km/h), abaixo do limite de velocidade do GPS. */
	private static final Duration TELEMETRY_INTERVAL = Duration.ofMinutes(2);
	private static final Duration TELEMETRY_BACKDATE = Duration.ofHours(1);

	private Instant lastTelemetryTimestamp;
	private int firstReturnStatus;
	private String firstReturnBody;
	private int secondReturnStatus;
	private String secondReturnBody;
	private Long lastReturnUsageId;

	@Quando("{string} reserva a bicicleta {string}")
	public void courierReservesBicycle(String email, String fleetId) throws Exception {
		send(email, post("/api/reservations").contentType(MediaType.APPLICATION_JSON)
				.content("{\"bicycleFleetId\":\"%s\"}".formatted(fleetId)));
	}

	@Então("a reserva responde com o código {int}")
	public void reservationRespondsWith(int status) {
		assertThat(context.lastStatus()).isEqualTo(status);
	}

	@Então("^o resumo da reserva indica taxa de reserva de (\\d+,\\d{2}) € e caução no estado \"([^\"]+)\"$")
	public void reservationSummaryShowsFeeAndDeposit(String fee, String depositStatus) {
		assertThat(readDecimal("$.reservationFeeAmount")).isEqualByComparingTo(parseEuro(fee));
		assertThat(context.<String>read("$.depositStatus")).isEqualTo(depositStatus);
	}

	@Então("^\"([^\"]+)\" tem um pagamento \"([^\"]+)\" de (\\d+,\\d{2}) € com estado \"([^\"]+)\"$")
	public void userHasPayment(String email, String type, String amount, String status) throws Exception {
		BigDecimal expectedAmount = parseEuro(amount);
		List<Map<String, Object>> payments = fetchPayments(email);
		assertThat(payments).anySatisfy(p -> {
			assertThat(p.get("type")).isEqualTo(type);
			assertThat(p.get("status")).isEqualTo(status);
			assertThat(new BigDecimal(p.get("amount").toString())).isEqualByComparingTo(expectedAmount);
		});
	}

	@Dado("que o meio de pagamento de {string} falha na autorização")
	public void paymentMethodFailsAuthorization(String email) {
		paymentGateway.failNextChargeForUser(email);
	}

	@Quando("{string} levanta diretamente a bicicleta {string}")
	public void courierPicksUpDirectly(String email, String fleetId) throws Exception {
		send(email, post("/api/rides/pickups").contentType(MediaType.APPLICATION_JSON)
				.content("{\"requestId\":\"%s\",\"bicycleFleetId\":\"%s\"}"
						.formatted(UUID.randomUUID(), fleetId)));
	}

	@Quando("{string} consulta a sua viagem ativa")
	public void courierReadsActiveRide(String email) throws Exception {
		send(email, get("/api/rides/me/active"));
	}

	@Então("^o resumo da viagem ativa indica taxa de reserva aplicada de (\\d+,\\d{2}) € e caução de (\\d+,\\d{2}) € no estado \"([^\"]+)\"$")
	public void activeRideSummaryShowsFeeAndDeposit(String fee, String depositAmount, String depositStatus) {
		assertThat(readDecimal("$.reservationFeeApplied")).isEqualByComparingTo(parseEuro(fee));
		assertThat(readDecimal("$.depositAmount")).isEqualByComparingTo(parseEuro(depositAmount));
		assertThat(context.<String>read("$.depositStatus")).isEqualTo(depositStatus);
	}

	@Dado("que {string} reservou e levantou a bicicleta {string}")
	public void courierReservedAndPickedUp(String email, String fleetId) throws Exception {
		courierReservesBicycle(email, fleetId);
		assertThat(context.lastStatus()).isEqualTo(201);
		courierPicksUpDirectly(email, fleetId);
		assertThat(context.lastStatus()).isEqualTo(200);
		assertThat(context.<String>read("$.outcome")).isEqualTo("STARTED");
	}

	@Quando("^chega telemetria GPS da bicicleta \"([^\"]+)\" com messageId \"([^\"]+)\" na posição (-?\\d+(?:\\.\\d+)?), (-?\\d+(?:\\.\\d+)?)$")
	public void gpsTelemetryArrives(String fleetId, String messageId, String latText, String lonText) {
		double lat = Double.parseDouble(latText);
		double lon = Double.parseDouble(lonText);
		UUID parsedId;
		try {
			parsedId = UUID.fromString(messageId);
		} catch (IllegalArgumentException e) {
			parsedId = UUID.nameUUIDFromBytes(messageId.getBytes(StandardCharsets.UTF_8));
		}
		telemetry.record(new TelemetryReading(
				fleetId,
				new BigDecimal("90"),
				nextTelemetryTimestamp(fleetId),
				parsedId,
				lat,
				lon));
	}

	@Então("^a viagem ativa de \"([^\"]+)\" regista distância aproximada de (\\d+,\\d{2}) km$")
	public void activeRideRecordsApproximateDistance(String email, String distance) throws Exception {
		courierReadsActiveRide(email);
		assertThat(context.lastStatus()).isEqualTo(200);
		assertThat(readDecimal("$.distanceKm")).isCloseTo(parseEuro(distance), within(new BigDecimal("0.05")));
	}

	@Dado("^a viagem ativa de \"([^\"]+)\" acumulou (\\d+,\\d{2}) km percorridos sem atraso$")
	public void activeRideAccumulatedDistanceWithoutDelay(String email, String distance) {
		Long userId = users.findByEmail(email).orElseThrow().getId();
		int updated = jdbc.update("""
				update usage_period
				   set distance_km = ?
				 where active_usage_id = (select id from usage where active_user_id = ?)
				""", parseEuro(distance), userId);
		assertThat(updated).isEqualTo(1);
	}

	@Dado("^a viagem ativa de \"([^\"]+)\" acumulou (\\d+,\\d{2}) km percorridos com duração de (\\d+)h(\\d{2})m(\\d{2})s$")
	public void activeRideAccumulatedDistanceWithDuration(String email, String distance, int hours, int minutes, int seconds) {
		activeRideAccumulatedDistanceWithoutDelay(email, distance);
		Long userId = users.findByEmail(email).orElseThrow().getId();
		Duration duration = Duration.ofHours(hours).plusMinutes(minutes).plusSeconds(seconds);
		Instant now = clock.instant();
		Instant startedAt = now.minus(duration);
		Instant returnDueAt = startedAt.plus(Duration.ofHours(10));
		int updated = jdbc.update("""
				update usage
				   set started_at = ?, return_due_at = ?
				 where active_user_id = ?
				""", Timestamp.from(startedAt), Timestamp.from(returnDueAt), userId);
		assertThat(updated).isEqualTo(1);
	}

	@Quando("{string} devolve a bicicleta no hub {string} com Idempotency-Key {string}")
	public void courierReturnsBicycle(String email, String hubId, String idempotencyKey) throws Exception {
		var response = performReturn(email, hubId, idempotencyKey);
		firstReturnStatus = response.getStatus();
		firstReturnBody = response.getContentAsString();
		if (firstReturnStatus >= 200 && firstReturnStatus < 300) {
			Number usageId = JsonPath.read(firstReturnBody, "$.usageId");
			lastReturnUsageId = usageId.longValue();
		}
	}

	@Quando("{string} repete a devolução no hub {string} com Idempotency-Key {string}")
	public void courierRepeatsReturn(String email, String hubId, String idempotencyKey) throws Exception {
		var response = performReturn(email, hubId, idempotencyKey);
		secondReturnStatus = response.getStatus();
		secondReturnBody = response.getContentAsString();
	}

	@Então("ambas as devoluções respondem com o código {int} e o mesmo resumo")
	public void bothReturnsRespondWithSameSummary(int status) {
		assertThat(firstReturnStatus).isEqualTo(status);
		assertThat(secondReturnStatus).isEqualTo(status);
		assertThat(secondReturnBody).isEqualTo(firstReturnBody);
	}

	@Então("a devolução responde com o código {int}")
	public void returnRespondsWith(int status) {
		assertThat(context.lastStatus()).isEqualTo(status);
	}

	@Então("^o resumo da devolução indica custo total de (\\d+,\\d{2}) €, taxa de reserva deduzida de (\\d+,\\d{2}) € e valor cobrado de (\\d+,\\d{2}) €$")
	public void returnSummaryShowsTotalFeeAndCharged(String total, String fee, String charged) {
		assertThat(readDecimal("$.totalCost")).isEqualByComparingTo(parseEuro(total));
		assertThat(readDecimal("$.reservationFeeApplied")).isEqualByComparingTo(parseEuro(fee));
		assertThat(readDecimal("$.chargedAmount")).isEqualByComparingTo(parseEuro(charged));
	}

	@Então("^o resumo da devolução indica custo total de (\\d+,\\d{2}) €, taxa de reserva deduzida de (\\d+,\\d{2}) € e reembolso de (\\d+,\\d{2}) €$")
	public void returnSummaryShowsTotalFeeAndRefunded(String total, String fee, String refunded) {
		assertThat(readDecimal("$.totalCost")).isEqualByComparingTo(parseEuro(total));
		assertThat(readDecimal("$.reservationFeeApplied")).isEqualByComparingTo(parseEuro(fee));
		assertThat(readDecimal("$.refundedAmount")).isEqualByComparingTo(parseEuro(refunded));
	}

	@Então("^o resumo da devolução indica sobretaxa de atraso de (\\d+,\\d{2}) €, custo total de (\\d+,\\d{2}) € e valor cobrado de (\\d+,\\d{2}) €$")
	public void returnSummaryShowsLateFeeTotalAndCharged(String lateFee, String total, String charged) {
		assertThat(readDecimal("$.lateFeeAmount")).isEqualByComparingTo(parseEuro(lateFee));
		assertThat(readDecimal("$.totalCost")).isEqualByComparingTo(parseEuro(total));
		assertThat(readDecimal("$.chargedAmount")).isEqualByComparingTo(parseEuro(charged));
	}

	@Então("o resumo da devolução indica caução no estado {string}")
	public void returnSummaryShowsDepositStatus(String depositStatus) {
		assertThat(context.<String>read("$.depositStatus")).isEqualTo(depositStatus);
	}

	@Então("o resumo da devolução indica pagamento no estado {string} e caução no estado {string}")
	@Então("o resumo do pagamento indica estado {string} e caução no estado {string}")
	public void summaryShowsPaymentAndDepositStatus(String paymentStatus, String depositStatus) {
		assertThat(context.<String>read("$.paymentStatus")).isEqualTo(paymentStatus);
		assertThat(context.<String>read("$.depositStatus")).isEqualTo(depositStatus);
	}

	@Dado("que o hub {string} está com {int} % de ocupação")
	public void hubIsAtOccupancy(String hubId, int percent) throws Exception {
		assertThat(percent).isEqualTo(100);
		send(UserSteps.ADMIN_EMAIL, get("/api/hubs"));
		assertThat(context.lastStatus()).isEqualTo(200);
		context.keepOnlyListed("identifier", hubId);
		int freeSlots = context.read("$.freeSlots");
		for (int i = 1; i <= freeSlots; i++) {
			String fillerBike = "filler-" + hubId + "-" + i;
			send(UserSteps.ADMIN_EMAIL, post("/api/bicycles").contentType(MediaType.APPLICATION_JSON)
					.content("{\"fleetId\":\"%s\",\"hubIdentifier\":\"%s\"}".formatted(fillerBike, hubId)));
			assertThat(context.lastStatus()).isEqualTo(201);
		}
	}

	@Então("^\"([^\"]+)\" tem apenas (\\d+) pagamento \"([^\"]+)\" de (\\d+,\\d{2}) € associado à viagem$")
	public void userHasExactPaymentsForRide(String email, int expectedCount, String type, String amount) throws Exception {
		BigDecimal expectedAmount = parseEuro(amount);
		List<Map<String, Object>> matching = fetchPayments(email).stream()
				.filter(p -> type.equals(p.get("type")))
				.filter(p -> p.get("usageId") != null
						&& (lastReturnUsageId == null || Long.valueOf(p.get("usageId").toString()).equals(lastReturnUsageId)))
				.filter(p -> new BigDecimal(p.get("amount").toString()).compareTo(expectedAmount) == 0)
				.toList();
		assertThat(matching).hasSize(expectedCount);
	}

	@Dado("que o meio de pagamento de {string} falha na cobrança final")
	public void paymentMethodFailsFinalCharge(String email) {
		paymentGateway.failNextChargeForUser(email);
	}

	@Dado("que o meio de pagamento de {string} volta a aceitar cobranças")
	public void paymentMethodAcceptsChargesAgain(String email) {
		paymentGateway.reset();
	}

	@Quando("{string} repete o pagamento da viagem com Idempotency-Key {string}")
	public void courierRetriesPayment(String email, String idempotencyKey) throws Exception {
		send(email, post("/api/rides/me/payment/retry")
				.header("Idempotency-Key", idempotencyKey));
	}

	@Então("a repetição do pagamento responde com o código {int}")
	public void retryPaymentRespondsWith(int status) {
		assertThat(context.lastStatus()).isEqualTo(status);
	}

	private MockHttpServletResponse performReturn(
			String email, String hubId, String idempotencyKey) throws Exception {
		return send(email, post("/api/rides/me/return")
				.header("Idempotency-Key", idempotencyKey)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"hubId\":\"%s\"}".formatted(hubId)));
	}

	private List<Map<String, Object>> fetchPayments(String email) throws Exception {
		send(email, get("/api/payments/me"));
		assertThat(context.lastStatus()).isEqualTo(200);
		return context.read("$");
	}

	/**
	 * Leituras espaçadas de forma realista para passarem a validação de velocidade do GPS. Na primeira leitura
	 * do cenário recua-se o início do período em uso, para que as leituras caiam dentro dele e não no futuro.
	 */
	private Instant nextTelemetryTimestamp(String fleetId) {
		if (lastTelemetryTimestamp == null) {
			Instant periodStart = clock.instant().minus(TELEMETRY_BACKDATE);
			int updated = jdbc.update("""
					update usage_period
					   set started_at = ?
					 where active_bicycle_id = (select id from bicycle where fleet_id = ?)
					""", Timestamp.from(periodStart), fleetId);
			assertThat(updated).isEqualTo(1);
			lastTelemetryTimestamp = periodStart;
		}
		lastTelemetryTimestamp = lastTelemetryTimestamp.plus(TELEMETRY_INTERVAL);
		return lastTelemetryTimestamp;
	}

	private BigDecimal readDecimal(String jsonPath) {
		Object value = context.read(jsonPath);
		assertThat(value).as("campo %s", jsonPath).isNotNull();
		return new BigDecimal(value.toString());
	}

	private static BigDecimal parseEuro(String value) {
		return new BigDecimal(value.replace(',', '.'));
	}

	private MockHttpServletResponse send(String email, MockHttpServletRequestBuilder request) throws Exception {
		request.header(HttpHeaders.AUTHORIZATION, "Bearer " + context.tokenOf(email));
		MockHttpServletResponse response = mvc.perform(request).andReturn().getResponse();
		context.rememberResponse(response);
		return response;
	}
}
