package pt.ua.tqs.mober.bdd;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.jayway.jsonpath.JsonPath;

import io.cucumber.java.Before;
import io.cucumber.java.pt.Dado;
import io.cucumber.java.pt.Então;
import io.cucumber.java.pt.Quando;
import pt.ua.tqs.mober.fleet.BicycleRepository;
import pt.ua.tqs.mober.fleet.HubRepository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * Passos da gestão de frota (US-ADM-01). O contexto Spring é o de {@link UserSteps};
 * todas as ações passam pela API real, com segurança e base de dados.
 */
public class FleetSteps {

	@Autowired
	MockMvc mvc;

	@Autowired
	HubRepository hubs;

	@Autowired
	BicycleRepository bicycles;

	@Autowired
	JdbcTemplate jdbc;

	private final Map<String, String> tokens = new HashMap<>();
	private final List<Integer> attempts = new ArrayList<>();
	private MockHttpServletResponse response;
	private long hubsBefore;
	private long bicyclesBefore;

	/** Cada cenário começa sem hubs nem bicicletas. */
	@Before
	public void removeFleetFromPreviousScenarios() {
		bicycles.deleteAll();
		hubs.deleteAll();
	}

	@Dado("que o administrador da frota tem sessão iniciada")
	public void fleetAdminIsLoggedIn() throws Exception {
		signIn(UserSteps.ADMIN_EMAIL);
	}

	@Dado("que existe o utilizador {string} com o role {string} e sessão iniciada")
	public void userIsLoggedIn(String email, String role) throws Exception {
		send(post("/api/users"), adminToken(), """
				{"name":"Conta","email":"%s","password":"%s","role":"%s"}""".formatted(email, UserSteps.PASSWORD, role));
		assertThat(response.getStatus()).isEqualTo(201);
		signIn(email);
	}

	@Dado("que existe o hub {string} com a capacidade {int}")
	public void hubExists(String identifier, int capacity) throws Exception {
		createHub(identifier, "Hub " + identifier, "40.6", "-8.6", capacity);
		assertThat(response.getStatus()).isEqualTo(201);
	}

	@Dado("que existe a bicicleta {string} no hub {string}")
	public void bicycleExists(String fleetId, String hub) throws Exception {
		registerBicycle(fleetId, hub);
		assertThat(response.getStatus()).isEqualTo(201);
	}

	/** Só para MANUTENCAO e RETIRADA, os estados que o administrador consegue pedir sem hub. */
	@Dado("que o administrador já pôs a bicicleta {string} no estado {string}")
	public void adminAlreadyChangedStatus(String fleetId, String status) throws Exception {
		if (!"DISPONIVEL".equals(status)) {
			changeStatus(fleetId, status, null);
			assertThat(response.getStatus()).isEqualTo(200);
		}
	}

	/** Estados que só os outros fluxos produzem (reserva, viagem, avaria): escritos diretamente na base. */
	@Dado("que a bicicleta {string} está no estado {string}")
	public void bicycleIsInState(String fleetId, String status) {
		// Uma bicicleta reservada continua no hub; em uso ou com suspeita de avaria já saiu dele
		String hubColumn = "RESERVADA".equals(status) ? "current_hub_id" : "NULL";
		jdbc.update("UPDATE bicycle SET status = ?, current_hub_id = " + hubColumn + " WHERE fleet_id = ?",
				status, fleetId);
	}

	@Quando("o administrador cria o hub {string} com o nome {string}, latitude {string}, longitude {string} e capacidade {int}")
	public void adminCreatesHub(String identifier, String name, String latitude, String longitude, int capacity)
			throws Exception {
		hubsBefore = hubs.count();
		createHub(identifier, name, latitude, longitude, capacity);
	}

	@Quando("o administrador regista a bicicleta {string} no hub {string}")
	public void adminRegistersBicycle(String fleetId, String hub) throws Exception {
		registerBicycle(fleetId, hub);
	}

	@Quando("o administrador pede o estado {string} para a bicicleta {string}")
	public void adminRequestsStatus(String status, String fleetId) throws Exception {
		changeStatus(fleetId, status, null);
	}

	@Quando("o administrador pede o estado {string} para a bicicleta {string} no hub {string}")
	public void adminRequestsStatusInHub(String status, String fleetId, String hub) throws Exception {
		changeStatus(fleetId, status, hub);
	}

	@Quando("o administrador lista as bicicletas no estado {string}")
	public void adminListsBicyclesByStatus(String status) throws Exception {
		send(get("/api/bicycles?status=" + status), adminToken(), null);
	}

	@Quando("{string} tenta criar um hub, registar uma bicicleta e retirar uma bicicleta")
	public void triesToChangeTheFleet(String email) throws Exception {
		hubsBefore = hubs.count();
		bicyclesBefore = bicycles.count();
		String token = tokens.get(email);
		attempts.add(send(post("/api/hubs"), token, """
				{"identifier":"hub-novo","name":"Novo","latitude":40.6,"longitude":-8.6,"capacity":3}"""));
		attempts.add(send(post("/api/bicycles"), token, """
				{"fleetId":"mober-bike-0099","hubIdentifier":"hub-forum"}"""));
		attempts.add(send(patch("/api/bicycles/mober-bike-0001/status"), token, "{\"status\":\"RETIRADA\"}"));
	}

	@Quando("alguém sem sessão consulta os hubs")
	public void anonymousListsHubs() throws Exception {
		send(get("/api/hubs"), null, null);
	}

	@Então("a frota responde com o código {int}")
	public void fleetRespondsWith(int status) {
		assertThat(response.getStatus()).isEqualTo(status);
	}

	@Então("todos os pedidos da frota respondem com o código {int}")
	public void allRequestsRespondWith(int status) {
		assertThat(attempts).isNotEmpty().containsOnly(status);
	}

	@Então("nenhum hub é criado")
	public void noHubIsCreated() {
		assertThat(hubs.count()).isEqualTo(hubsBefore);
	}

	@Então("nenhum hub nem bicicleta é criado ou alterado")
	public void nothingIsCreatedOrChanged() throws Exception {
		assertThat(hubs.count()).isEqualTo(hubsBefore);
		assertThat(bicycles.count()).isEqualTo(bicyclesBefore);
		assertThat(bicycleStatus("mober-bike-0001")).isEqualTo("DISPONIVEL");
	}

	@Então("o hub {string} tem {int} vaga(s) livre(s)")
	public void hubHasFreeSlots(String identifier, int freeSlots) throws Exception {
		send(get("/api/hubs/" + identifier), adminToken(), null);
		assertThat(response.getStatus()).isEqualTo(200);
		assertThat(JsonPath.<Integer>read(response.getContentAsString(), "$.freeSlots")).isEqualTo(freeSlots);
	}

	@Então("a bicicleta {string} está {string} no hub {string}")
	public void bicycleIsInHub(String fleetId, String status, String hub) throws Exception {
		readBicycle(fleetId);
		assertThat(JsonPath.<String>read(response.getContentAsString(), "$.status")).isEqualTo(status);
		assertThat(JsonPath.<String>read(response.getContentAsString(), "$.hubIdentifier")).isEqualTo(hub);
	}

	@Então("a bicicleta {string} está {string} fora de qualquer hub")
	public void bicycleIsOutsideAnyHub(String fleetId, String status) throws Exception {
		readBicycle(fleetId);
		assertThat(JsonPath.<String>read(response.getContentAsString(), "$.status")).isEqualTo(status);
		assertThat(JsonPath.<String>read(response.getContentAsString(), "$.hubIdentifier")).isNull();
	}

	@Então("a bicicleta {string} continua {string}")
	public void bicycleKeepsStatus(String fleetId, String status) throws Exception {
		assertThat(bicycleStatus(fleetId)).isEqualTo(status);
	}

	@Então("a bateria da bicicleta {string} é desconhecida e não é elegível para reserva")
	public void batteryIsUnknownAndNotEligible(String fleetId) throws Exception {
		readBicycle(fleetId);
		assertThat(JsonPath.<Object>read(response.getContentAsString(), "$.batteryPercent")).isNull();
		assertThat(JsonPath.<Boolean>read(response.getContentAsString(), "$.eligibleForBooking")).isFalse();
	}

	@Então("a lista contém apenas a bicicleta {string}")
	public void listContainsOnly(String fleetId) throws Exception {
		assertThat(JsonPath.<List<String>>read(response.getContentAsString(), "$[*].fleetId"))
				.containsExactly(fleetId);
	}

	@Então("{string} consegue consultar os hubs e as bicicletas")
	public void canReadTheFleet(String email) throws Exception {
		assertThat(send(get("/api/hubs"), tokens.get(email), null)).isEqualTo(200);
		assertThat(send(get("/api/bicycles"), tokens.get(email), null)).isEqualTo(200);
	}

	@Então("{string} não consegue consultar os hubs nem as bicicletas")
	public void cannotReadTheFleet(String email) throws Exception {
		assertThat(send(get("/api/hubs"), tokens.get(email), null)).isEqualTo(403);
		assertThat(send(get("/api/bicycles"), tokens.get(email), null)).isEqualTo(403);
	}

	private void createHub(String identifier, String name, String latitude, String longitude, int capacity)
			throws Exception {
		send(post("/api/hubs"), adminToken(), """
				{"identifier":"%s","name":"%s","latitude":%s,"longitude":%s,"capacity":%d}"""
				.formatted(identifier, name, latitude, longitude, capacity));
	}

	private void registerBicycle(String fleetId, String hub) throws Exception {
		send(post("/api/bicycles"), adminToken(), """
				{"fleetId":"%s","hubIdentifier":"%s"}""".formatted(fleetId, hub));
	}

	private void changeStatus(String fleetId, String status, String hub) throws Exception {
		String body = hub == null
				? "{\"status\":\"%s\"}".formatted(status)
				: "{\"status\":\"%s\",\"hubIdentifier\":\"%s\"}".formatted(status, hub);
		send(patch("/api/bicycles/" + fleetId + "/status"), adminToken(), body);
	}

	private void readBicycle(String fleetId) throws Exception {
		assertThat(send(get("/api/bicycles/" + fleetId), adminToken(), null)).isEqualTo(200);
	}

	/** Lê o estado sem substituir a resposta do passo que está a ser verificado. */
	private String bicycleStatus(String fleetId) {
		return bicycles.findByFleetId(fleetId).orElseThrow().getStatus().name();
	}

	private int send(MockHttpServletRequestBuilder request, String token, String json) throws Exception {
		if (token != null) {
			request.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
		}
		if (json != null) {
			request.contentType(MediaType.APPLICATION_JSON).content(json);
		}
		response = mvc.perform(request).andReturn().getResponse();
		return response.getStatus();
	}

	private void signIn(String email) throws Exception {
		send(post("/api/auth/login"), null, """
				{"email":"%s","password":"%s"}""".formatted(email, UserSteps.PASSWORD));
		assertThat(response.getStatus()).isEqualTo(200);
		tokens.put(email, JsonPath.read(response.getContentAsString(), "$.token"));
	}

	private String adminToken() throws Exception {
		if (!tokens.containsKey(UserSteps.ADMIN_EMAIL)) {
			signIn(UserSteps.ADMIN_EMAIL);
		}
		return tokens.get(UserSteps.ADMIN_EMAIL);
	}
}
