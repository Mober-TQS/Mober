package pt.ua.tqs.mober.bdd;

import java.lang.reflect.Method;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import io.cucumber.java.Before;
import io.cucumber.java.pt.Dado;
import io.cucumber.java.pt.Então;
import io.cucumber.java.pt.Quando;
import pt.ua.tqs.mober.fleet.SimulatedPaymentGateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** Passos da reserva e do levantamento (US-EST-08); as sessões e a última resposta são as de {@link FleetSteps}. */
public class RideSteps {

	@Autowired
	MockMvc mvc;

	@Autowired
	JdbcTemplate jdbc;

	@Autowired
	FleetScenarioContext context;

	@Autowired
	SimulatedPaymentGateway paymentGateway;

	@Autowired
	ApplicationContext applicationContext;

	/**
	 * Depois dos tickets (que os referem) e antes das outras limpezas: reportes, pagamentos, utilizações e reservas
	 * referem bicicletas, hubs e contas.
	 */
	@Before(order = 1)
	public void removeRidesAndReservationsFromPreviousScenarios() {
		jdbc.update("delete from fault_report");
		jdbc.update("delete from pickup_command");
		jdbc.update("delete from pickup_attempt");
		jdbc.update("delete from payment");
		jdbc.update("delete from telemetry_receipt");
		jdbc.update("delete from usage_period");
		jdbc.update("delete from usage");
		jdbc.update("delete from reservation");
		jdbc.update("delete from deposit_authorization");
		// As tarifas alteradas num cenário não podem passar para o seguinte
		jdbc.update("delete from pricing_change");
		paymentGateway.reset();
		resetDepositService();
	}

	private void resetDepositService() {
		try {
			Object depositService = applicationContext.getBean("simulatedDepositService");
			Method reset = depositService.getClass().getMethod("reset");
			reset.setAccessible(true);
			reset.invoke(depositService);
		} catch (ReflectiveOperationException e) {
			throw new IllegalStateException("Não foi possível reiniciar o SimulatedDepositService.", e);
		}
	}

	@Dado("que {string} reservou a bicicleta {string}")
	public void reserved(String email, String fleetId) throws Exception {
		triesToReserve(email, fleetId);
		assertThat(context.lastStatus()).isEqualTo(201);
	}

	@Dado("que {string} está em viagem com a bicicleta {string}")
	public void isRiding(String email, String fleetId) throws Exception {
		reserved(email, fleetId);
		picksUp(email);
		assertThat(context.lastStatus()).isEqualTo(200);
	}

	@Quando("{string} tenta reservar a bicicleta {string}")
	public void triesToReserve(String email, String fleetId) throws Exception {
		send(email, post("/api/reservations").contentType(MediaType.APPLICATION_JSON)
				.content("{\"bicycleFleetId\":\"%s\"}".formatted(fleetId)));
	}

	@Então("a reserva é recusada porque a bicicleta não é elegível")
	public void reservationIsRefused() {
		assertThat(context.lastStatus()).isEqualTo(409);
		assertThat(context.<String>readEvenOnError("$.code")).isEqualTo("BICYCLE_NOT_ELIGIBLE");
	}

	/** O levantamento de sempre, com a bicicleta da reserva ativa e uma referência de pedido nova. */
	@Quando("{string} levanta a bicicleta reservada")
	public void picksUp(String email) throws Exception {
		send(email, get("/api/reservations/me/active"));
		assertThat(context.lastStatus()).as("reserva ativa de %s", email).isEqualTo(200);
		String fleetId = context.read("$.bicycleFleetId");
		send(email, post("/api/rides/pickups").contentType(MediaType.APPLICATION_JSON)
				.content("{\"requestId\":\"%s\",\"bicycleFleetId\":\"%s\"}".formatted(UUID.randomUUID(), fleetId)));
	}

	@Então("o levantamento responde com o código {int}")
	public void pickUpRespondsWith(int status) {
		assertThat(context.lastStatus()).isEqualTo(status);
	}

	private void send(String email, MockHttpServletRequestBuilder request) throws Exception {
		request.header(HttpHeaders.AUTHORIZATION, "Bearer " + context.tokenOf(email));
		context.rememberResponse(mvc.perform(request).andReturn().getResponse());
	}
}
