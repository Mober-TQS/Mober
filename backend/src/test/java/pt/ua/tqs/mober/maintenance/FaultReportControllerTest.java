package pt.ua.tqs.mober.maintenance;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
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

import pt.ua.tqs.mober.user.Role;
import pt.ua.tqs.mober.user.SecurityConfig;
import pt.ua.tqs.mober.user.User;
import pt.ua.tqs.mober.user.UserRepository;

import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Contrato HTTP do reporte de avaria, validações e permissões (BR-EST08-04, 05 e 08). */
@WebMvcTest(FaultReportController.class)
@Import(SecurityConfig.class)
class FaultReportControllerTest {

	private static final FaultReportService.FaultReportView VIEW = new FaultReportService.FaultReportView(9L,
			"bike-1", TicketStatus.ABERTO, Instant.parse("2026-12-11T10:00:00Z"));

	@Autowired
	MockMvc mvc;

	@Autowired
	JwtEncoder encoder;

	@MockitoBean
	FaultReportService service;

	@MockitoBean
	UserRepository users;

	@Test
	void acceptsAReportWithItsLocation() throws Exception {
		when(service.report(5L, "Travões", new BigDecimal("40.6412"), new BigDecimal("-8.6501"))).thenReturn(VIEW);

		send(Role.COURIER, "{\"description\":\"Travões\",\"latitude\":40.6412,\"longitude\":-8.6501}")
				.andExpect(status().isCreated())
				.andExpect(jsonPath("$.ticketId").value(9))
				.andExpect(jsonPath("$.fleetId").value("bike-1"))
				.andExpect(jsonPath("$.status").value("ABERTO"))
				.andExpect(jsonPath("$.dueAt").value("2026-12-11T10:00:00Z"));
	}

	@ParameterizedTest
	@ValueSource(ints = { 1, 1000 })
	void acceptsADescriptionWithinTheLimitsAndNoLocation(int length) throws Exception {
		when(service.report(5L, "a".repeat(length), null, null)).thenReturn(VIEW);

		send(Role.COURIER, "{\"description\":\"%s\"}".formatted("a".repeat(length)))
				.andExpect(status().isCreated())
				.andExpect(jsonPath("$.ticketId").value(9));
	}

	@ParameterizedTest
	@CsvSource({ "90,180", "-90,-180" })
	void acceptsCoordinatesAtTheLimits(String latitude, String longitude) throws Exception {
		when(service.report(5L, "Travões", new BigDecimal(latitude), new BigDecimal(longitude))).thenReturn(VIEW);

		send(Role.COURIER, report("Travões", latitude, longitude)).andExpect(status().isCreated());
	}

	static Stream<String> invalidReports() {
		// cada pedido tem um só erro, para cada validação ter um teste que só ela faz passar
		return Stream.of("{}", "{\"description\":\"\"}", "{\"description\":\"   \"}",
				"{\"description\":\"%s\"}".formatted("a".repeat(1001)),
				"{\"description\":\"Travões\",\"latitude\":40.6}",
				"{\"description\":\"Travões\",\"longitude\":-8.6}",
				report("Travões", "90.0000001", "0"), report("Travões", "-90.0000001", "0"),
				report("Travões", "0", "180.0000001"), report("Travões", "0", "-180.0000001"));
	}

	@ParameterizedTest
	@MethodSource("invalidReports")
	void anInvalidReportIsAnswered400AndTheRideGoesOn(String body) throws Exception {
		send(Role.COURIER, body).andExpect(status().isBadRequest());

		verifyNoInteractions(service);
	}

	@Test
	void reportingWithoutARideIsAnswered409() throws Exception {
		when(service.report(5L, "Travões", null, null))
				.thenThrow(new TicketException.Conflict("Não tens uma viagem em curso"));

		send(Role.COURIER, "{\"description\":\"Travões\"}")
				.andExpect(status().isConflict())
				.andExpect(jsonPath("$.detail").value("Não tens uma viagem em curso"));
	}

	@ParameterizedTest
	@EnumSource(names = { "ADMIN", "OPERATOR" })
	void otherRolesAreForbidden(Role role) throws Exception {
		send(role, "{\"description\":\"Travões\"}").andExpect(status().isForbidden());

		verifyNoInteractions(service);
	}

	@Test
	void withoutATokenTheRequestIsUnauthorized() throws Exception {
		mvc.perform(post("/api/fault-reports").contentType(MediaType.APPLICATION_JSON)
				.content("{\"description\":\"Travões\"}"))
				.andExpect(status().isUnauthorized());

		verifyNoInteractions(service);
	}

	private static String report(String description, String latitude, String longitude) {
		return "{\"description\":\"%s\",\"latitude\":%s,\"longitude\":%s}".formatted(description, latitude, longitude);
	}

	private ResultActions send(Role role, String body) throws Exception {
		when(users.findById(5L)).thenReturn(Optional.of(new User("Conta", "conta@mober.test", "hash", role)));
		JwtClaimsSet claims = JwtClaimsSet.builder().subject("5").expiresAt(Instant.now().plusSeconds(60)).build();
		JwsHeader header = JwsHeader.with(MacAlgorithm.HS256).build();
		String token = encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
		return mvc.perform(post("/api/fault-reports").header("Authorization", "Bearer " + token)
				.contentType(MediaType.APPLICATION_JSON).content(body));
	}
}
