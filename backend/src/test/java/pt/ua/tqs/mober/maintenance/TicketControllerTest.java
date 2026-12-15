package pt.ua.tqs.mober.maintenance;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import pt.ua.tqs.mober.fleet.BicycleStatus;
import pt.ua.tqs.mober.maintenance.TicketService.Assignee;
import pt.ua.tqs.mober.maintenance.TicketService.TicketView;
import pt.ua.tqs.mober.user.Role;
import pt.ua.tqs.mober.user.SecurityConfig;
import pt.ua.tqs.mober.user.User;
import pt.ua.tqs.mober.user.UserRepository;

import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Contrato HTTP dos tickets e permissões (BR-MAN-07), com a segurança real e o serviço simulado. */
@WebMvcTest(TicketController.class)
@Import(SecurityConfig.class)
class TicketControllerTest {

	private static final Instant NOW = Instant.parse("2026-12-07T10:00:00Z");
	private static final TicketView VIEW = new TicketView(1L, "bike-1", BicycleStatus.DISPONIVEL, "Fórum",
			TicketType.AVARIA, TicketStatus.EM_CURSO, TicketOrigin.MANUAL, "Travões", NOW, NOW.plusSeconds(60), null,
			SlaState.EM_RISCO, new Assignee(7L, "Carlos"), null, null, null, null, 0);

	@Autowired
	MockMvc mvc;

	@Autowired
	JwtEncoder encoder;

	@MockitoBean
	TicketService service;

	@MockitoBean
	UserRepository users;

	@Test
	void listsTicketsWithTheRequestedFilters() throws Exception {
		when(service.list(TicketStatus.EM_CURSO, SlaState.EM_RISCO)).thenReturn(List.of(VIEW));

		send(Role.ADMIN, get("/api/tickets?status=EM_CURSO&sla=EM_RISCO"), null)
				.andExpect(status().isOk())
				.andExpect(jsonPath("$[0].fleetId").value("bike-1"))
				.andExpect(jsonPath("$[0].sla").value("EM_RISCO"))
				.andExpect(jsonPath("$[0].dueAt").value("2026-12-07T10:01:00Z"))
				.andExpect(jsonPath("$[0].assignee.name").value("Carlos"));
	}

	@ParameterizedTest
	@ValueSource(ints = { 1, 1000 })
	void createsATicketWithADescriptionWithinTheLimits(int length) throws Exception {
		when(service.create("bike-1", TicketType.AVARIA, "a".repeat(length))).thenReturn(VIEW);

		send(Role.ADMIN, post("/api/tickets"), ticket("bike-1", "AVARIA", "a".repeat(length)))
				.andExpect(status().isCreated())
				.andExpect(jsonPath("$.id").value(1));
	}

	static Stream<String> invalidTickets() {
		// cada pedido tem um só campo errado, para cada validação ter um teste que só ela faz passar
		return Stream.of(ticket("", "AVARIA", "Travões"), ticket("b".repeat(65), "AVARIA", "Travões"),
				ticket("bike-1", "OUTRO", "Travões"), "{\"fleetId\":\"bike-1\",\"description\":\"Travões\"}",
				ticket("bike-1", "AVARIA", " "), ticket("bike-1", "AVARIA", "a".repeat(1001)));
	}

	@ParameterizedTest
	@MethodSource("invalidTickets")
	void anInvalidTicketIsAnswered400(String body) throws Exception {
		send(Role.ADMIN, post("/api/tickets"), body).andExpect(status().isBadRequest());

		verifyNoInteractions(service);
	}

	@Test
	void assignsATicket() throws Exception {
		when(service.assign(1L, 7L)).thenReturn(VIEW);

		send(Role.ADMIN, patch("/api/tickets/1/assignee"), "{\"operatorId\":7}")
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.status").value("EM_CURSO"));
	}

	@Test
	void anAssignmentWithoutAnOperatorIsAnswered400() throws Exception {
		send(Role.ADMIN, patch("/api/tickets/1/assignee"), "{}").andExpect(status().isBadRequest());

		verifyNoInteractions(service);
	}

	@Test
	void brokenRulesAreExplained() throws Exception {
		when(service.assign(1L, 7L))
				.thenThrow(new TicketException.NotFound("não existe"))
				.thenThrow(new TicketException.Conflict("concluído"))
				.thenThrow(new TicketException.InvalidRequest("inválido"));

		expectProblem(404, "não existe");
		expectProblem(409, "concluído");
		expectProblem(400, "inválido");
	}

	@Test
	void operatorListsAndClaimsTickets() throws Exception {
		when(service.list(TicketStatus.ABERTO, null)).thenReturn(List.of(VIEW));
		when(service.claim(1L, 5L)).thenReturn(VIEW);

		send(Role.OPERATOR, get("/api/tickets?status=ABERTO"), null)
				.andExpect(status().isOk())
				.andExpect(jsonPath("$[0].id").value(1));
		send(Role.OPERATOR, patch("/api/tickets/1/claim"), null)
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.status").value("EM_CURSO"));
	}

	@Test
	void theOperatorOfTheSessionClosesATicket() throws Exception {
		when(service.close(1L, 5L, "Travões afinados", "hub-forum", 0)).thenReturn(VIEW);

		send(Role.OPERATOR, patch("/api/tickets/1/close"), closure("\"Travões afinados\"", "hub-forum"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.id").value(1));
	}

	static Stream<String> invalidClosures() {
		return Stream.of(closure("\" \"", "hub-forum"), closure("null", "hub-forum"), "{\"hubIdentifier\":\"hub-forum\"}",
				closure("\"" + "a".repeat(1001) + "\"", "hub-forum"), closure("\"Reparada\"", "h".repeat(65)));
	}

	@ParameterizedTest
	@MethodSource("invalidClosures")
	void anInvalidClosureIsAnswered400(String body) throws Exception {
		send(Role.OPERATOR, patch("/api/tickets/1/close"), body).andExpect(status().isBadRequest());

		verifyNoInteractions(service);
	}

	@Test
	void unauthorizedRolesAreForbiddenPerEndpoint() throws Exception {
		send(Role.COURIER, get("/api/tickets"), null).andExpect(status().isForbidden());
		send(Role.COURIER, post("/api/tickets"), ticket("bike-1", "AVARIA", "Travões")).andExpect(status().isForbidden());
		send(Role.COURIER, patch("/api/tickets/1/assignee"), "{\"operatorId\":7}").andExpect(status().isForbidden());
		send(Role.COURIER, patch("/api/tickets/1/claim"), null).andExpect(status().isForbidden());

		send(Role.OPERATOR, post("/api/tickets"), ticket("bike-1", "AVARIA", "Travões")).andExpect(status().isForbidden());
		send(Role.OPERATOR, patch("/api/tickets/1/assignee"), "{\"operatorId\":7}").andExpect(status().isForbidden());
		send(Role.ADMIN, patch("/api/tickets/1/claim"), null).andExpect(status().isForbidden());
		send(Role.ADMIN, patch("/api/tickets/1/close"), closure("\"Reparada\"", "hub-forum"))
				.andExpect(status().isForbidden());
		send(Role.COURIER, patch("/api/tickets/1/close"), closure("\"Reparada\"", "hub-forum"))
				.andExpect(status().isForbidden());

		verifyNoInteractions(service);
	}

	@Test
	void withoutATokenEveryRequestIsUnauthorized() throws Exception {
		mvc.perform(get("/api/tickets")).andExpect(status().isUnauthorized());
		mvc.perform(post("/api/tickets")).andExpect(status().isUnauthorized());
		mvc.perform(patch("/api/tickets/1/assignee")).andExpect(status().isUnauthorized());
		mvc.perform(patch("/api/tickets/1/claim")).andExpect(status().isUnauthorized());
		mvc.perform(patch("/api/tickets/1/close")).andExpect(status().isUnauthorized());
	}

	private void expectProblem(int expected, String detail) throws Exception {
		send(Role.ADMIN, patch("/api/tickets/1/assignee"), "{\"operatorId\":7}")
				.andExpect(status().is(expected))
				.andExpect(jsonPath("$.detail").value(detail));
	}

	private static String ticket(String fleetId, String type, String description) {
		return "{\"fleetId\":\"%s\",\"type\":\"%s\",\"description\":\"%s\"}".formatted(fleetId, type, description);
	}

	/** As notas vão como JSON, para se poder enviar {@code null}. */
	private static String closure(String jsonNotes, String hubIdentifier) {
		return "{\"notes\":%s,\"hubIdentifier\":\"%s\"}".formatted(jsonNotes, hubIdentifier);
	}

	private ResultActions send(Role role, MockHttpServletRequestBuilder request, String body) throws Exception {
		when(users.findById(5L)).thenReturn(Optional.of(new User("Conta", "conta@mober.test", "hash", role)));
		JwtClaimsSet claims = JwtClaimsSet.builder().subject("5").expiresAt(Instant.now().plusSeconds(60)).build();
		JwsHeader header = JwsHeader.with(MacAlgorithm.HS256).build();
		request.header("Authorization",
				"Bearer " + encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue());
		return mvc.perform(body == null ? request : request.contentType(MediaType.APPLICATION_JSON).content(body));
	}
}
