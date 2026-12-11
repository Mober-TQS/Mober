package pt.ua.tqs.mober.bdd;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.jayway.jsonpath.JsonPath;

import io.cucumber.java.Before;
import io.cucumber.java.en.Given;
import io.cucumber.java.en.Then;
import io.cucumber.java.en.When;
import io.cucumber.spring.CucumberContextConfiguration;
import pt.ua.tqs.mober.TestDatabaseConfig;
import pt.ua.tqs.mober.user.UserRepository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** Passos Gherkin: todas as ações passam pela API real, com segurança e base de dados. */
@CucumberContextConfiguration
@SpringBootTest(properties = {
		"mober.admin.email=" + UserSteps.ADMIN_EMAIL,
		"mober.admin.password=" + UserSteps.PASSWORD })
@AutoConfigureMockMvc
@Import({TestDatabaseConfig.class, pt.ua.tqs.mober.fleet.PickupMqttTestConfig.class})
public class UserSteps {

	static final String ADMIN_EMAIL = "admin@mober.test";
	static final String PASSWORD = "password-de-teste";

	@Autowired
	MockMvc mvc;

	@Autowired
	UserRepository users;

	// O Cucumber cria uma instância por cenário, por isso este estado não passa entre cenários
	private final Map<String, String> tokens = new HashMap<>();
	private final List<Integer> attempts = new ArrayList<>();
	private MockHttpServletResponse response;
	private long accountsBefore;

	/** Cada cenário começa só com o administrador inicial. */
	@Before
	public void removeAccountsFromPreviousScenarios() {
		users.deleteAll(users.findAll().stream()
				.filter(user -> !user.getEmail().equals(ADMIN_EMAIL))
				.toList());
	}

	@Given("que o administrador tem sessão iniciada")
	public void adminIsLoggedIn() throws Exception {
		signIn(ADMIN_EMAIL);
	}

	@Given("que existe a conta {string} com o role {string}")
	public void accountExists(String email, String role) throws Exception {
		createAccount(email, role);
		assertThat(response.getStatus()).isEqualTo(201);
	}

	@Given("que o utilizador {string} com o role {string} tem sessão iniciada")
	public void userIsLoggedIn(String email, String role) throws Exception {
		accountExists(email, role);
		signIn(email);
	}

	@When("me registo com o email {string}")
	public void register(String email) throws Exception {
		register("Estafeta", email, PASSWORD);
	}

	@When("me registo com o nome {string}, o email {string} e a password {string}")
	public void register(String name, String email, String password) throws Exception {
		send(post("/api/auth/register"), null, """
				{"name":"%s","email":"%s","password":"%s"}""".formatted(name, email, password));
	}

	@When("me registo com o email {string} a pedir o role {string}")
	public void registerAskingForRole(String email, String role) throws Exception {
		send(post("/api/auth/register"), null, account(email, role));
	}

	@When("inicio sessão com o email {string}")
	public void logIn(String email) throws Exception {
		logIn(email, PASSWORD);
	}

	@When("inicio sessão com o email {string} e a password {string}")
	public void logIn(String email, String password) throws Exception {
		send(post("/api/auth/login"), null, """
				{"email":"%s","password":"%s"}""".formatted(email, password));
	}

	@When("consulto o perfil sem token")
	public void readProfileWithoutToken() throws Exception {
		send(get("/api/users/me"), null, null);
	}

	@When("{string} renova a sessão")
	public void renewSession(String email) throws Exception {
		send(post("/api/auth/refresh"), tokens.get(email), null);
		tokens.put(email, JsonPath.read(response.getContentAsString(), "$.token"));
	}

	@When("o administrador cria a conta {string} com o role {string}")
	public void createAccount(String email, String role) throws Exception {
		send(post("/api/users"), adminToken(), account(email, role));
	}

	@When("{string} tenta listar, criar e alterar contas")
	public void triesToManageAccounts(String email) throws Exception {
		accountsBefore = users.count();
		String token = tokens.get(email);
		attempts.add(send(get("/api/users"), token, null));
		attempts.add(send(post("/api/users"), token, account("novo@mober.test", "ADMIN")));
		attempts.add(send(patch("/api/users/" + idOf(email)), token, "{\"role\":\"ADMIN\"}"));
	}

	@When("o administrador muda o role de {string} para {string}")
	public void changeRole(String email, String role) throws Exception {
		updateAsAdmin(email, "{\"role\":\"%s\"}".formatted(role));
	}

	// "Given ... And o administrador suspende" também usa este passo
	@When("o administrador suspende a conta {string}")
	public void suspend(String email) throws Exception {
		updateAsAdmin(email, "{\"suspended\":true}");
	}

	@When("o administrador reativa a conta {string}")
	public void reactivate(String email) throws Exception {
		updateAsAdmin(email, "{\"suspended\":false}");
	}

	@When("o administrador tenta suspender a própria conta")
	public void adminSuspendsOwnAccount() throws Exception {
		send(patch("/api/users/" + idOf(ADMIN_EMAIL)), adminToken(), "{\"suspended\":true}");
	}

	@Then("o pedido é aceite")
	public void requestIsAccepted() {
		assertThat(response.getStatus()).isBetween(200, 299);
	}

	@Then("o pedido é recusado com o código {int}")
	public void requestIsRejected(int status) {
		assertThat(response.getStatus()).isEqualTo(status);
	}

	@Then("todos os pedidos são recusados com o código {int}")
	public void allRequestsAreRejected(int status) {
		assertThat(attempts).isNotEmpty().containsOnly(status);
	}

	@Then("não recebo nenhum token")
	public void noTokenIsReturned() throws Exception {
		assertThat(response.getContentAsString()).doesNotContain("\"token\"");
	}

	@Then("o perfil de {string} mostra o role {string}")
	public void profileShowsRole(String email, String role) throws Exception {
		if (!tokens.containsKey(email)) {
			tokens.put(email, JsonPath.read(response.getContentAsString(), "$.token"));
		}
		assertThat(send(get("/api/users/me"), tokens.get(email), null)).isEqualTo(200);
		assertThat(JsonPath.<String>read(response.getContentAsString(), "$.email")).isEqualTo(email);
		assertThat(JsonPath.<String>read(response.getContentAsString(), "$.role")).isEqualTo(role);
	}

	@Then("a conta {string} fica com o role {string}")
	public void accountHasRole(String email, String role) {
		assertThat(users.findByEmail(email).orElseThrow().getRole().name()).isEqualTo(role);
	}

	@Then("{string} consegue iniciar sessão com o role {string}")
	public void canLogInWithRole(String email, String role) throws Exception {
		signIn(email);
		assertThat(JsonPath.<String>read(response.getContentAsString(), "$.user.role")).isEqualTo(role);
	}

	@Then("nenhuma conta é criada nem alterada")
	public void noAccountChanged() {
		assertThat(users.count()).isEqualTo(accountsBefore);
		assertThat(users.findAll())
				.filteredOn(user -> !user.getEmail().equals(ADMIN_EMAIL))
				.noneMatch(user -> user.getRole().name().equals("ADMIN"));
	}

	@Then("{string} pode listar contas")
	public void canListAccounts(String email) throws Exception {
		assertThat(send(get("/api/users"), tokens.get(email), null)).isEqualTo(200);
	}

	@Then("{string} não pode listar contas")
	public void cannotListAccounts(String email) throws Exception {
		assertThat(send(get("/api/users"), tokens.get(email), null)).isEqualTo(403);
	}

	@Then("a sessão já iniciada por {string} deixa de ser aceite")
	public void existingSessionIsRejected(String email) throws Exception {
		assertThat(send(get("/api/users/me"), tokens.get(email), null)).isEqualTo(401);
		assertThat(send(post("/api/auth/refresh"), tokens.get(email), null)).isEqualTo(401);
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
		logIn(email);
		assertThat(response.getStatus()).isEqualTo(200);
		tokens.put(email, JsonPath.read(response.getContentAsString(), "$.token"));
	}

	/** Token do administrador sem substituir a resposta do passo que está a ser verificado. */
	private String adminToken() throws Exception {
		if (!tokens.containsKey(ADMIN_EMAIL)) {
			signIn(ADMIN_EMAIL);
		}
		return tokens.get(ADMIN_EMAIL);
	}

	private void updateAsAdmin(String email, String json) throws Exception {
		assertThat(send(patch("/api/users/" + idOf(email)), adminToken(), json)).isEqualTo(200);
	}

	private String account(String email, String role) {
		return """
				{"name":"Conta","email":"%s","password":"%s","role":"%s"}""".formatted(email, PASSWORD, role);
	}

	private long idOf(String email) {
		return users.findByEmail(email).orElseThrow().getId();
	}
}
