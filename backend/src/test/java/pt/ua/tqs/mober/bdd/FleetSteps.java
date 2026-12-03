package pt.ua.tqs.mober.bdd;

import java.util.List;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import io.cucumber.java.Before;
import io.cucumber.java.pt.Dado;
import io.cucumber.java.pt.Então;
import io.cucumber.java.pt.Quando;
import pt.ua.tqs.mober.fleet.BicycleRepository;
import pt.ua.tqs.mober.fleet.BicycleStatus;
import pt.ua.tqs.mober.fleet.FleetTestData;
import pt.ua.tqs.mober.fleet.HubRepository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * Passos da gestão de frota (US-ADM-01). O contexto Spring é o de {@link UserSteps}; todas as ações passam pela
 * API real, com segurança e base de dados.
 *
 * <p>Os passos {@code @Quando} fazem os pedidos; os passos {@code @Então} só verificam a última resposta, guardada
 * em {@link FleetScenarioContext}. Para verificar o efeito de uma ação noutro recurso, o cenário faz primeiro a
 * consulta num {@code @Quando} (por exemplo, "o administrador consulta o hub").
 */
public class FleetSteps {

	@Autowired
	MockMvc mvc;

	@Autowired
	HubRepository hubs;

	@Autowired
	BicycleRepository bicycles;

	@Autowired
	FleetScenarioContext context;

	/** Cada cenário começa sem hubs nem bicicletas. */
	@Before
	public void removeFleetFromPreviousScenarios() {
		bicycles.deleteAll();
		hubs.deleteAll();
	}

	// ---------------------------------------------------------------- Dado

	@Dado("que o administrador da frota tem sessão iniciada")
	public void fleetAdminIsLoggedIn() throws Exception {
		signIn(UserSteps.ADMIN_EMAIL);
	}

	@Dado("que existe o utilizador {string} com o role {string} e sessão iniciada")
	public void userIsLoggedIn(String email, String role) throws Exception {
		send(post("/api/users"), adminToken(), """
				{"name":"Conta","email":"%s","password":"%s","role":"%s"}""".formatted(email, UserSteps.PASSWORD, role));
		assertThat(context.lastStatus()).isEqualTo(201);
		signIn(email);
	}

	@Dado("que existe o hub {string} com a capacidade {int}")
	public void hubExists(String identifier, int capacity) throws Exception {
		createHub(adminToken(), identifier, "Hub " + identifier, "40.6", "-8.6", capacity);
		assertThat(context.lastStatus()).isEqualTo(201);
	}

	@Dado("que existe a bicicleta {string} no hub {string}")
	public void bicycleExists(String fleetId, String hub) throws Exception {
		registerBicycle(adminToken(), fleetId, hub);
		assertThat(context.lastStatus()).isEqualTo(201);
	}

	/** Estados que o administrador consegue pedir sem hub; DISPONIVEL já é o estado inicial. */
	@Dado("que o administrador já pôs a bicicleta {string} no estado {string}")
	public void adminAlreadyChangedStatus(String fleetId, String status) throws Exception {
		if (!"DISPONIVEL".equals(status)) {
			changeStatus(adminToken(), fleetId, status, null);
			assertThat(context.lastStatus()).isEqualTo(200);
		}
	}

	/** Estados que só os outros fluxos produzem (reserva, viagem, avaria), preparados através do repositório. */
	@Dado("que a bicicleta {string} está no estado {string}")
	public void bicycleIsInStateOfAnotherFlow(String fleetId, String status) {
		FleetTestData.putInStateOfAnotherFlow(bicycles, fleetId, BicycleStatus.valueOf(status));
	}

	// ---------------------------------------------------------------- Quando: administrador

	@Quando("o administrador cria o hub {string} com o nome {string}, latitude {string}, longitude {string} e capacidade {int}")
	public void adminCreatesHub(String identifier, String name, String latitude, String longitude, int capacity)
			throws Exception {
		createHub(adminToken(), identifier, name, latitude, longitude, capacity);
	}

	@Quando("o administrador regista a bicicleta {string} no hub {string}")
	public void adminRegistersBicycle(String fleetId, String hub) throws Exception {
		registerBicycle(adminToken(), fleetId, hub);
	}

	@Quando("o administrador pede o estado {string} para a bicicleta {string}")
	public void adminRequestsStatus(String status, String fleetId) throws Exception {
		changeStatus(adminToken(), fleetId, status, null);
	}

	@Quando("o administrador pede o estado {string} para a bicicleta {string} no hub {string}")
	public void adminRequestsStatusInHub(String status, String fleetId, String hub) throws Exception {
		changeStatus(adminToken(), fleetId, status, hub);
	}

	@Quando("o administrador consulta o hub {string}")
	public void adminReadsHub(String identifier) throws Exception {
		send(get("/api/hubs/" + identifier), adminToken(), null);
	}

	@Quando("o administrador lista os hubs")
	public void adminListsHubs() throws Exception {
		send(get("/api/hubs"), adminToken(), null);
	}

	@Quando("o administrador consulta a bicicleta {string}")
	public void adminReadsBicycle(String fleetId) throws Exception {
		send(get("/api/bicycles/" + fleetId), adminToken(), null);
	}

	@Quando("o administrador lista as bicicletas no estado {string}")
	public void adminListsBicyclesByStatus(String status) throws Exception {
		send(get("/api/bicycles?status=" + status), adminToken(), null);
	}

	// ---------------------------------------------------------------- Quando: outros utilizadores

	@Quando("{string} tenta criar o hub {string}")
	public void userTriesToCreateHub(String email, String identifier) throws Exception {
		createHub(context.tokenOf(email), identifier, "Hub " + identifier, "40.6", "-8.6", 3);
	}

	@Quando("{string} tenta registar a bicicleta {string} no hub {string}")
	public void userTriesToRegisterBicycle(String email, String fleetId, String hub) throws Exception {
		registerBicycle(context.tokenOf(email), fleetId, hub);
	}

	@Quando("{string} tenta pedir o estado {string} para a bicicleta {string}")
	public void userTriesToChangeStatus(String email, String status, String fleetId) throws Exception {
		changeStatus(context.tokenOf(email), fleetId, status, null);
	}

	@Quando("{string} consulta os hubs")
	public void userListsHubs(String email) throws Exception {
		send(get("/api/hubs"), context.tokenOf(email), null);
	}

	@Quando("{string} consulta as bicicletas")
	public void userListsBicycles(String email) throws Exception {
		send(get("/api/bicycles"), context.tokenOf(email), null);
	}

	@Quando("alguém sem sessão consulta os hubs")
	public void anonymousListsHubs() throws Exception {
		send(get("/api/hubs"), null, null);
	}

	// ---------------------------------------------------------------- Então: só a última resposta

	@Então("a frota responde com o código {int}")
	public void fleetRespondsWith(int status) {
		assertThat(context.lastStatus()).isEqualTo(status);
	}

	@Então("a resposta da frota explica que {string}")
	public void fleetResponseExplains(String reason) {
		assertThat(context.<String>readEvenOnError("$.detail")).contains(reason);
	}

	@Então("o hub {string} tem {int} vaga(s) livre(s)")
	public void hubHasFreeSlots(String identifier, int freeSlots) {
		assertThat(context.<String>read("$.identifier")).isEqualTo(identifier);
		assertThat(context.<Integer>read("$.freeSlots")).isEqualTo(freeSlots);
	}

	@Então("a lista de hubs está vazia")
	public void hubListIsEmpty() {
		assertThat(context.<List<Object>>read("$")).isEmpty();
	}

	@Então("a bicicleta {string} está {string} no hub {string}")
	public void bicycleIsInHub(String fleetId, String status, String hub) {
		assertThat(context.<String>read("$.fleetId")).isEqualTo(fleetId);
		assertThat(context.<String>read("$.status")).isEqualTo(status);
		assertThat(context.<String>read("$.hubIdentifier")).isEqualTo(hub);
	}

	@Então("a bicicleta {string} está {string} fora de qualquer hub")
	public void bicycleIsOutsideAnyHub(String fleetId, String status) {
		assertThat(context.<String>read("$.fleetId")).isEqualTo(fleetId);
		assertThat(context.<String>read("$.status")).isEqualTo(status);
		assertThat(context.<String>read("$.hubIdentifier")).isNull();
	}

	@Então("a bicicleta {string} tem o estado {string}")
	public void bicycleHasStatus(String fleetId, String status) {
		assertThat(context.<String>read("$.fleetId")).isEqualTo(fleetId);
		assertThat(context.<String>read("$.status")).isEqualTo(status);
	}

	@Então("a bateria da bicicleta {string} é desconhecida e não é elegível para reserva")
	public void batteryIsUnknownAndNotEligible(String fleetId) {
		assertThat(context.<String>read("$.fleetId")).isEqualTo(fleetId);
		assertThat(context.<Object>read("$.batteryPercent")).isNull();
		assertThat(context.<Boolean>read("$.eligibleForBooking")).isFalse();
	}

	@Então("a lista contém apenas a bicicleta {string}")
	public void listContainsOnly(String fleetId) {
		assertThat(context.<List<String>>read("$[*].fleetId")).containsExactly(fleetId);
	}

	// ---------------------------------------------------------------- pedidos

	private void createHub(String token, String identifier, String name, String latitude, String longitude,
			int capacity) throws Exception {
		send(post("/api/hubs"), token, """
				{"identifier":"%s","name":"%s","latitude":%s,"longitude":%s,"capacity":%d}"""
				.formatted(identifier, name, latitude, longitude, capacity));
	}

	private void registerBicycle(String token, String fleetId, String hub) throws Exception {
		send(post("/api/bicycles"), token, """
				{"fleetId":"%s","hubIdentifier":"%s"}""".formatted(fleetId, hub));
	}

	private void changeStatus(String token, String fleetId, String status, String hub) throws Exception {
		String body = hub == null
				? "{\"status\":\"%s\"}".formatted(status)
				: "{\"status\":\"%s\",\"hubIdentifier\":\"%s\"}".formatted(status, hub);
		send(patch("/api/bicycles/" + fleetId + "/status"), token, body);
	}

	private void send(MockHttpServletRequestBuilder request, String token, String json) throws Exception {
		if (token != null) {
			request.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
		}
		if (json != null) {
			request.contentType(MediaType.APPLICATION_JSON).content(json);
		}
		context.rememberResponse(mvc.perform(request).andReturn().getResponse());
	}

	private void signIn(String email) throws Exception {
		send(post("/api/auth/login"), null, """
				{"email":"%s","password":"%s"}""".formatted(email, UserSteps.PASSWORD));
		assertThat(context.lastStatus()).isEqualTo(200);
		context.rememberToken(email, context.read("$.token"));
	}

	private String adminToken() throws Exception {
		if (!context.hasToken(UserSteps.ADMIN_EMAIL)) {
			signIn(UserSteps.ADMIN_EMAIL);
		}
		return context.tokenOf(UserSteps.ADMIN_EMAIL);
	}
}
