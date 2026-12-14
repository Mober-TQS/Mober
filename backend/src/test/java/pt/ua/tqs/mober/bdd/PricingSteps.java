package pt.ua.tqs.mober.bdd;

import java.math.BigDecimal;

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

	private void send(String email, MockHttpServletRequestBuilder request) throws Exception {
		request.header(HttpHeaders.AUTHORIZATION, "Bearer " + context.tokenOf(email));
		context.rememberResponse(mvc.perform(request).andReturn().getResponse());
	}
}
