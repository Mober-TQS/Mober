package pt.ua.tqs.mober.bdd;

import java.util.List;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import io.cucumber.java.Before;
import io.cucumber.java.en.Given;
import io.cucumber.java.en.Then;
import io.cucumber.java.en.When;
import pt.ua.tqs.mober.fleet.BicycleRepository;
import pt.ua.tqs.mober.maintenance.Ticket;
import pt.ua.tqs.mober.maintenance.TicketRepository;
import pt.ua.tqs.mober.maintenance.TicketStatus;
import pt.ua.tqs.mober.maintenance.TicketTestData;
import pt.ua.tqs.mober.maintenance.TicketType;
import pt.ua.tqs.mober.user.UserRepository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * Passos dos tickets de manutenção (US-ADM-02, US-OP-01, US-OP-02); as sessões e a última resposta são as de
 * {@link FleetSteps}.
 */
public class TicketSteps {

	@Autowired
	MockMvc mvc;

	@Autowired
	TicketRepository tickets;

	@Autowired
	BicycleRepository bicycles;

	@Autowired
	UserRepository users;

	@Autowired
	FleetScenarioContext context;

	/** Antes das outras limpezas: os tickets referem bicicletas e contas. */
	@Before(order = 0)
	public void removeTicketsFromPreviousScenarios() {
		tickets.deleteAll();
	}

	@Given("que a bicicleta {string} tem um ticket a {int} minutos do prazo")
	public void ticketDueIn(String fleetId, int minutes) {
		TicketTestData.dueIn(tickets, bicycles.findByFleetId(fleetId).orElseThrow(), minutes);
	}

	@Given("que a bicicleta {string} tem um ticket concluído")
	public void closedTicket(String fleetId) {
		TicketTestData.closedOnTime(tickets, bicycles.findByFleetId(fleetId).orElseThrow());
	}

	@When("o administrador cria um ticket {string} para a bicicleta {string}")
	public void adminCreatesTicket(String type, String fleetId) throws Exception {
		createTicket(UserSteps.ADMIN_EMAIL, type, fleetId);
	}

	@When("{string} tenta criar um ticket {string} para a bicicleta {string}")
	public void createTicket(String email, String type, String fleetId) throws Exception {
		send(email, post("/api/tickets").contentType(MediaType.APPLICATION_JSON).content("""
				{"fleetId":"%s","type":"%s","description":"Travões gastos"}""".formatted(fleetId, type)));
	}

	@When("o administrador atribui o ticket da bicicleta {string} a {string}")
	public void adminAssigns(String fleetId, String email) throws Exception {
		Ticket ticket = tickets.findAllWithDetails().stream()
				.filter(candidate -> candidate.getBicycle().getFleetId().equals(fleetId))
				.findFirst().orElseThrow();
		Long operator = users.findByEmail(email).orElseThrow().getId();
		send(UserSteps.ADMIN_EMAIL, patch("/api/tickets/" + ticket.getId() + "/assignee")
				.contentType(MediaType.APPLICATION_JSON).content("{\"operatorId\":%d}".formatted(operator)));
	}

	@When("o administrador lista os tickets")
	public void adminLists() throws Exception {
		listTickets(UserSteps.ADMIN_EMAIL);
	}

	@When("{string} tenta listar os tickets")
	public void listTickets(String email) throws Exception {
		send(email, get("/api/tickets"));
	}

	@When("o administrador lista os tickets com o SLA {string}")
	public void adminListsBySla(String sla) throws Exception {
		send(UserSteps.ADMIN_EMAIL, get("/api/tickets?sla=" + sla));
	}

	@Given("que existe um ticket {string} aberto para a bicicleta {string}")
	public void openTicketExists(String type, String fleetId) throws Exception {
		createTicket(UserSteps.ADMIN_EMAIL, type, fleetId);
		assertThat(context.lastStatus()).isEqualTo(201);
	}

	@When("o utilizador {string} consulta os tickets com o estado {string}")
	public void userListsByStatus(String email, String status) throws Exception {
		send(email, get("/api/tickets?status=" + status));
	}

	@When("o utilizador {string} assume esse ticket")
	public void userClaimsLatestTicket(String email) throws Exception {
		Ticket ticket = tickets.findAllWithDetails().get(0);
		send(email, patch("/api/tickets/" + ticket.getId() + "/claim"));
	}

	@When("o utilizador {string} assume o ticket {long}")
	public void userClaimsTicketById(String email, long id) throws Exception {
		send(email, patch("/api/tickets/" + id + "/claim"));
	}

	@Then("a lista de tickets tem {int} ticket para a bicicleta {string}")
	public void listHasTicketForBike(int count, String fleetId) {
		List<String> fleetIds = context.read("$[*].fleetId");
		assertThat(fleetIds).hasSize(count).contains(fleetId);
	}

	@Then("o ticket está {string} atribuído a {string}")
	public void ticketInDatabaseIsAssignedTo(String status, String email) {
		Ticket persisted = tickets.findAllWithDetails().get(0);
		assertThat(persisted.getStatus()).isEqualTo(TicketStatus.valueOf(status));
		assertThat(persisted.getAssignee().getId())
				.isEqualTo(users.findByEmail(email).orElseThrow().getId());
	}

	@Then("o ticket está {string} com o SLA {string} e sem responsável")
	public void ticketIsUnassigned(String status, String sla) {
		assertThat(context.<String>read("$.status")).isEqualTo(status);
		assertThat(context.<String>read("$.sla")).isEqualTo(sla);
		assertThat(context.<Object>read("$.assignee")).isNull();
	}

	@Then("o ticket está {string} e o responsável é {string}")
	public void ticketIsAssigned(String status, String email) {
		assertThat(context.<String>read("$.status")).isEqualTo(status);
		assertThat(context.<Number>read("$.assignee.id").longValue())
				.isEqualTo(users.findByEmail(email).orElseThrow().getId());
	}

	@Then("a lista de tickets mostra por ordem as bicicletas {string}")
	public void listShows(String fleetIds) {
		assertThat(context.<List<String>>read("$[*].fleetId")).containsExactly(fleetIds.split(", "));
	}

	@Then("a lista de tickets mostra por ordem os SLA {string}")
	public void listShowsSlas(String slas) {
		assertThat(context.<List<String>>read("$[*].sla")).containsExactly(slas.split(", "));
	}

	// ---- fecho (US-OP-02) ----

	@When("o utilizador {string} assume o ticket {string} da bicicleta {string}")
	public void userClaims(String email, String type, String fleetId) throws Exception {
		send(email, patch("/api/tickets/" + ticket(type, fleetId).getId() + "/claim"));
	}

	@When("o utilizador {string} fecha o ticket {string} da bicicleta {string} com as notas {string}")
	public void userCloses(String email, String type, String fleetId, String notes) throws Exception {
		close(email, ticket(type, fleetId).getId(), notes, null);
	}

	@When("o utilizador {string} fecha o ticket {string} da bicicleta {string} com as notas {string} e o hub {string}")
	public void userClosesIntoHub(String email, String type, String fleetId, String notes, String hub)
			throws Exception {
		close(email, ticket(type, fleetId).getId(), notes, hub);
	}

	@When("o utilizador {string} fecha o ticket {string} da bicicleta {string} com notas de {int} caracteres")
	public void userClosesWithNotesOfLength(String email, String type, String fleetId, int length) throws Exception {
		close(email, ticket(type, fleetId).getId(), "a".repeat(length), null);
	}

	@When("o utilizador {string} fecha o ticket {long} com as notas {string}")
	public void userClosesById(String email, long id, String notes) throws Exception {
		close(email, id, notes, null);
	}

	@Then("o ticket {string} da bicicleta {string} está {string}")
	public void ticketHasStatus(String type, String fleetId, String status) {
		assertThat(ticket(type, fleetId).getStatus()).isEqualTo(TicketStatus.valueOf(status));
	}

	@Then("o ticket {string} da bicicleta {string} está {string} com as notas {string}")
	public void ticketHasNotes(String type, String fleetId, String status, String notes) {
		Ticket persisted = ticket(type, fleetId);
		assertThat(persisted.getStatus()).isEqualTo(TicketStatus.valueOf(status));
		assertThat(persisted.getResolutionNotes()).isEqualTo(notes);
	}

	@Then("o ticket {string} da bicicleta {string} está {string} atribuído a {string}")
	public void ticketIsAssignedTo(String type, String fleetId, String status, String email) {
		Ticket persisted = ticket(type, fleetId);
		assertThat(persisted.getStatus()).isEqualTo(TicketStatus.valueOf(status));
		assertThat(persisted.getAssignee().getId()).isEqualTo(users.findByEmail(email).orElseThrow().getId());
	}

	/** O SLA é calculado em cada leitura e não é guardado: vê-se na resposta do fecho. */
	@Then("o ticket {string} da bicicleta {string} está {string} com o SLA {string}")
	public void closedTicketHasSla(String type, String fleetId, String status, String sla) {
		assertThat(context.<String>read("$.type")).isEqualTo(type);
		assertThat(context.<String>read("$.fleetId")).isEqualTo(fleetId);
		assertThat(context.<String>read("$.status")).isEqualTo(status);
		assertThat(context.<String>read("$.sla")).isEqualTo(sla);
	}

	/** O ticket de um tipo de uma bicicleta: nos cenários, cada bicicleta tem no máximo um de cada tipo. */
	private Ticket ticket(String type, String fleetId) {
		return tickets.findAllWithDetails().stream()
				.filter(candidate -> candidate.getBicycle().getFleetId().equals(fleetId)
						&& candidate.getType() == TicketType.valueOf(type))
				.findFirst().orElseThrow();
	}

	/** O hub só vai no pedido quando o cenário o indica. */
	private void close(String email, long id, String notes, String hub) throws Exception {
		String body = hub == null ? "{\"notes\":\"%s\"}".formatted(notes)
				: "{\"notes\":\"%s\",\"hubIdentifier\":\"%s\"}".formatted(notes, hub);
		send(email, patch("/api/tickets/" + id + "/close").contentType(MediaType.APPLICATION_JSON).content(body));
	}

	private void send(String email, MockHttpServletRequestBuilder request) throws Exception {
		request.header(HttpHeaders.AUTHORIZATION, "Bearer " + context.tokenOf(email));
		context.rememberResponse(mvc.perform(request).andReturn().getResponse());
	}
}
