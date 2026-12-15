package pt.ua.tqs.mober.bdd;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.MockMvc;

import io.cucumber.java.en.Then;
import io.cucumber.java.en.When;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/** Passos do painel global do administrador (US-ADM-05); as sessões e a última resposta são as de {@link FleetSteps}. */
public class DashboardSteps {

	@Autowired
	MockMvc mvc;

	@Autowired
	FleetScenarioContext context;

	@When("o administrador consulta o painel global")
	public void adminOpensDashboard() throws Exception {
		context.rememberResponse(mvc.perform(get("/api/admin/dashboard")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + context.tokenOf(UserSteps.ADMIN_EMAIL)))
				.andReturn().getResponse());
	}

	@Then("o painel mostra {int} bicicleta(s) no estado {string}")
	public void dashboardShowsBicyclesInStatus(int total, String status) {
		assertThat(context.<Integer>read("$.fleet.byStatus." + status)).isEqualTo(total);
	}

	@Then("a frota ativa tem {int} bicicletas com {int} % de disponibilidade")
	public void activeFleetAndAvailability(int activeTotal, int percent) {
		assertThat(context.<Integer>read("$.fleet.activeTotal")).isEqualTo(activeTotal);
		assertThat(context.<Double>read("$.fleet.availabilityRate")).isCloseTo(percent / 100.0, within(0.001));
	}

	@Then("o painel mostra {int} de {int} tickets concluídos, uma taxa de resolução de {int} %")
	public void ticketResolution(int closed, int total, int percent) {
		assertThat(context.<Integer>read("$.tickets.byStatus.CONCLUIDO")).isEqualTo(closed);
		assertThat(context.<Integer>read("$.tickets.total")).isEqualTo(total);
		assertThat(context.<Double>read("$.tickets.resolutionRate")).isCloseTo(percent / 100.0, within(0.001));
	}
}
