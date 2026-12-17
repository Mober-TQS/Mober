package pt.ua.tqs.mober;

import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import pt.ua.tqs.mober.user.Role;
import pt.ua.tqs.mober.user.User;
import pt.ua.tqs.mober.user.UserRepository;

import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** O Swagger documenta todos os erros como ProblemDetail: os que não passam pelos controladores também o são. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestDatabaseConfig.class)
class ProblemResponsesIT {

	@Autowired
	MockMvc mvc;

	@Autowired
	UserRepository users;

	@Autowired
	JwtEncoder encoder;

	private String token(Role role) {
		User user = users.saveAndFlush(new User("Conta", role.name().toLowerCase() + "-" + UUID.randomUUID() + "@mober.test",
				"hash", role));
		var claims = JwtClaimsSet.builder().subject(user.getId().toString()).issuedAt(Instant.now())
				.expiresAt(Instant.now().plusSeconds(600)).build();
		return "Bearer " + encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims))
				.getTokenValue();
	}

	private static void isProblem(ResultActions result, int status) throws Exception {
		result.andExpect(status().is(status))
				.andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
				.andExpect(jsonPath("$.status").value(status))
				.andExpect(jsonPath("$.title").isNotEmpty());
	}

	@Test
	void withoutATokenTheAnswerIsAProblemAndKeepsTheBearerChallenge() throws Exception {
		var result = mvc.perform(get("/api/hubs"));
		isProblem(result, 401);
		result.andExpect(header().string("WWW-Authenticate", startsWith("Bearer")))
				.andExpect(jsonPath("$.detail").value("Sem token, ou token inválido ou expirado."))
				.andExpect(jsonPath("$.instance").value("/api/hubs"));
	}

	@Test
	void anInvalidTokenIsAProblem() throws Exception {
		isProblem(mvc.perform(get("/api/hubs").header("Authorization", "Bearer abc")), 401);
	}

	@Test
	void theWrongRoleIsAProblem() throws Exception {
		var result = mvc.perform(get("/api/admin/dashboard").header("Authorization", token(Role.COURIER)));
		isProblem(result, 403);
		result.andExpect(jsonPath("$.detail").value("O perfil da conta não tem acesso a esta operação."));
	}

	@Test
	void anInvalidBodyIsAProblem() throws Exception {
		isProblem(mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON).content("{}")), 400);
	}

	@Test
	void aResponseStatusExceptionIsAProblemWithItsReason() throws Exception {
		var result = mvc.perform(get("/api/hubs/availability").param("latitude", "40.6")
				.header("Authorization", token(Role.COURIER)));
		isProblem(result, 400);
		result.andExpect(jsonPath("$.detail").isNotEmpty());
	}

	@Test
	void aMalformedIdIsAProblem() throws Exception {
		isProblem(mvc.perform(patch("/api/users/abc").header("Authorization", token(Role.ADMIN))
				.contentType(MediaType.APPLICATION_JSON).content("{\"suspended\":true}")), 400);
	}
}
