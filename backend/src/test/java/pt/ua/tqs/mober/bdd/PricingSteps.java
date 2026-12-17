package pt.ua.tqs.mober.bdd;

import java.math.BigDecimal;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import io.cucumber.java.pt.Então;
import io.cucumber.java.pt.Quando;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/** Passos das tarifas (US-ADM-04); as sessões e a última resposta são as de {@link FleetSteps}. */
public class PricingSteps {

	@Autowired
	MockMvc mvc;

	@Autowired
	JdbcTemplate jdbc;

	@Autowired
	FleetScenarioContext context;

	@Quando("o administrador define a caução em {string} € e o preço por quilómetro em {string} €")
	public void adminSetsThePricing(String deposit, String price) throws Exception {
		triesToSetThePricing(UserSteps.ADMIN_EMAIL, deposit, price);
	}

	/** Os valores seguem como texto, tal como a página os envia. */
	@Quando("{string} tenta definir a caução em {string} € e o preço por quilómetro em {string} €")
	public void triesToSetThePricing(String email, String deposit, String price) throws Exception {
		send(email, put("/api/pricing").contentType(MediaType.APPLICATION_JSON)
				.content("{\"depositAmount\":\"%s\",\"pricePerKm\":\"%s\"}".formatted(deposit, price)));
	}

	@Quando("{string} consulta as tarifas")
	public void readsThePricing(String email) throws Exception {
		send(email, get("/api/pricing"));
	}

	@Então("a alteração das tarifas responde com o código {int}")
	public void updateRespondsWith(int status) {
		assertThat(context.lastStatus()).isEqualTo(status);
	}

	@Então("as tarifas mostram a caução de {string} € e o preço de {string} € por quilómetro")
	public void pricingShows(String deposit, String price) {
		assertThat(new BigDecimal(context.<Number>read("$.depositAmount").toString())).isEqualByComparingTo(deposit);
		assertThat(new BigDecimal(context.<Number>read("$.pricePerKm").toString())).isEqualByComparingTo(price);
	}

	@Então("não fica nenhuma alteração no histórico das tarifas")
	public void noChangeIsRecorded() {
		assertThat(jdbc.queryForObject("select count(*) from pricing_change", Integer.class)).isZero();
	}

	@Quando("{string} reserva a bicicleta {string} aceitando a caução de {string} € e o preço de {string} € por quilómetro")
	public void reservesAccepting(String email, String fleetId, String deposit, String price) throws Exception {
		send(email, post("/api/reservations").contentType(MediaType.APPLICATION_JSON).content(
				"{\"bicycleFleetId\":\"%s\",\"expectedDepositAmount\":%s,\"expectedPricePerKm\":%s}"
						.formatted(fleetId, deposit, price)));
	}

	@Então("a reserva é recusada porque os valores mudaram")
	public void reservationIsRefusedBecauseThePricingChanged() {
		assertThat(context.lastStatus()).isEqualTo(409);
		assertThat(context.<String>readEvenOnError("$.code")).isEqualTo("PRICE_CHANGED");
	}

	@Então("{string} não fica com nenhum pagamento nem caução")
	public void nothingIsChargedNorAuthorized(String email) {
		assertPaymentsAndDeposits(email, 0);
	}

	@Então("{string} fica com um só pagamento e uma só caução")
	public void chargedAndAuthorizedOnce(String email) {
		assertPaymentsAndDeposits(email, 1);
	}

	@Então("{string} não fica com nenhuma reserva ativa")
	public void noReservationIsActive(String email) throws Exception {
		send(email, get("/api/reservations/me/active"));
		assertThat(context.lastStatus()).isEqualTo(204);
	}

	@Então("a bicicleta {string} continua disponível")
	public void bicycleIsStillAvailable(String fleetId) {
		assertThat(jdbc.queryForObject("select status from bicycle where fleet_id = ?", String.class, fleetId))
				.isEqualTo("DISPONIVEL");
	}

	@Então("a reserva indica a caução de {string} € e o preço de {string} € por quilómetro")
	public void reservationShows(String deposit, String price) {
		pricingShows(deposit, price);
	}

	@Quando("{string} levanta diretamente a bicicleta {string} aceitando a caução de {string} € e o preço de {string} € por quilómetro")
	public void picksUpAccepting(String email, String fleetId, String deposit, String price) throws Exception {
		send(email, post("/api/rides/pickups").contentType(MediaType.APPLICATION_JSON).content(
				"{\"requestId\":\"%s\",\"bicycleFleetId\":\"%s\",\"expectedDepositAmount\":%s,\"expectedPricePerKm\":%s}"
						.formatted(UUID.randomUUID(), fleetId, deposit, price)));
	}

	@Então("o levantamento direto começa a viagem")
	public void directPickupStartsTheRide() {
		assertThat(context.lastStatus()).isEqualTo(200);
		assertThat(context.<String>read("$.outcome")).isEqualTo("STARTED");
	}

	@Então("o levantamento é recusado porque os valores mudaram")
	public void pickUpIsRefusedBecauseThePricingChanged() {
		reservationIsRefusedBecauseThePricingChanged();
	}

	@Então("a viagem ativa indica a caução de {string} € e o preço de {string} € por quilómetro")
	public void activeRideShows(String deposit, String price) {
		assertThat(context.lastStatus()).isEqualTo(200);
		pricingShows(deposit, price);
	}

	/** Procurada pelo utilizador: uma segunda autorização, de qualquer montante, faz falhar o passo. */
	@Então("{string} fica com uma só caução, de {string} €")
	public void hasASingleDepositOf(String email, String amount) {
		Long userId = jdbc.queryForObject("select id from users where email = ?", Long.class, email);
		assertThat(jdbc.queryForList("select amount from deposit_authorization where user_id = ?", BigDecimal.class, userId))
				.singleElement().satisfies(found -> assertThat(found).isEqualByComparingTo(amount));
	}

	/** O identificador é lido à parte: falha se a conta não existir, em vez de contar sempre zero. */
	private void assertPaymentsAndDeposits(String email, int expected) {
		Long userId = jdbc.queryForObject("select id from users where email = ?", Long.class, email);
		for (String table : new String[] { "payment", "deposit_authorization" }) {
			assertThat(jdbc.queryForObject("select count(*) from " + table + " where user_id = ?", Integer.class, userId))
					.as(table).isEqualTo(expected);
		}
	}

	private void send(String email, MockHttpServletRequestBuilder request) throws Exception {
		request.header(HttpHeaders.AUTHORIZATION, "Bearer " + context.tokenOf(email));
		context.rememberResponse(mvc.perform(request).andReturn().getResponse());
	}
}
