package pt.ua.tqs.mober.bdd;

import java.math.BigDecimal;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import io.cucumber.java.pt.Então;
import io.cucumber.java.pt.Quando;
import pt.ua.tqs.mober.user.UserRepository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** Passos do reporte de avaria (US-EST-08); a viagem é preparada pelos passos de {@link RideSteps}. */
public class FaultReportSteps {

	@Autowired
	MockMvc mvc;

	@Autowired
	UserRepository users;

	@Autowired
	FleetScenarioContext context;

	@Quando("{string} reporta a avaria {string} na latitude {string} e longitude {string}")
	public void reportsWithLocation(String email, String description, String latitude, String longitude)
			throws Exception {
		report(email, "{\"description\":\"%s\",\"latitude\":%s,\"longitude\":%s}"
				.formatted(description, latitude, longitude));
	}

	@Quando("{string} reporta a avaria {string} sem localização")
	public void reportsWithoutLocation(String email, String description) throws Exception {
		report(email, "{\"description\":\"%s\"}".formatted(description));
	}

	@Quando("{string} reporta a avaria {string} só com a latitude {string}")
	public void reportsWithHalfALocation(String email, String description, String latitude) throws Exception {
		report(email, "{\"description\":\"%s\",\"latitude\":%s}".formatted(description, latitude));
	}

	@Quando("{string} consulta a viagem em curso")
	public void readsOpenRide(String email) throws Exception {
		send(email, get("/api/rides/me/active"));
	}

	@Então("o reporte responde com o código {int}")
	public void reportRespondsWith(int status) {
		assertThat(context.lastStatus()).isEqualTo(status);
	}

	@Então("não há nenhuma viagem em curso")
	public void thereIsNoOpenRide() {
		assertThat(context.lastStatus()).isEqualTo(204);
	}

	@Então("há um ticket aberto da bicicleta {string} reportado por {string} na latitude {string} e longitude {string}")
	public void thereIsAReportedTicket(String fleetId, String email, String latitude, String longitude) {
		assertThat(context.<Integer>read("$.length()")).isEqualTo(1);
		assertThat(context.<String>read("$[0].fleetId")).isEqualTo(fleetId);
		assertThat(context.<String>read("$[0].type")).isEqualTo("AVARIA");
		assertThat(context.<String>read("$[0].origin")).isEqualTo("REPORTE");
		assertThat(context.<String>read("$[0].status")).isEqualTo("ABERTO");
		assertThat(context.<Number>read("$[0].reporter.id").longValue())
				.isEqualTo(users.findByEmail(email).orElseThrow().getId());
		assertThat(new BigDecimal(context.<Number>read("$[0].latitude").toString())).isEqualByComparingTo(latitude);
		assertThat(new BigDecimal(context.<Number>read("$[0].longitude").toString())).isEqualByComparingTo(longitude);
	}

	private void report(String email, String json) throws Exception {
		send(email, post("/api/fault-reports").contentType(MediaType.APPLICATION_JSON).content(json));
	}

	private void send(String email, MockHttpServletRequestBuilder request) throws Exception {
		request.header(HttpHeaders.AUTHORIZATION, "Bearer " + context.tokenOf(email));
		context.rememberResponse(mvc.perform(request).andReturn().getResponse());
	}
}
