package pt.ua.tqs.mober.user;

import java.time.Instant;
import java.util.Base64;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import com.jayway.jsonpath.JsonPath;

import pt.ua.tqs.mober.TestDatabaseConfig;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Verificações técnicas de segurança que não são critérios de aceitação.
 * O comportamento visível para o utilizador está nos cenários de {@code resources/features}.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestDatabaseConfig.class)
class AuthIT {

	private static final String PASSWORD = "password-de-teste";

	@Autowired
	MockMvc mvc;

	@Autowired
	UserRepository users;

	@Autowired
	JwtEncoder jwtEncoder;

	@Test
	void passwordIsStoredHashedAndNeverReturned() throws Exception {
		register("andre@mober.test", PASSWORD)
				.andExpect(status().isCreated())
				.andExpect(jsonPath("$.passwordHash").doesNotExist())
				.andExpect(jsonPath("$.password").doesNotExist());

		assertThat(users.findByEmail("andre@mober.test").orElseThrow().getPasswordHash())
				.startsWith("$2")
				.doesNotContain(PASSWORD);
	}

	@Test
	void passwordsBeyondTheBcryptLimitAreRejectedWithoutServerErrors() throws Exception {
		// 40 caracteres, mas 80 bytes
		register("rui@mober.test", "é".repeat(40)).andExpect(status().isBadRequest());

		register("rita@mober.test", PASSWORD).andExpect(status().isCreated());
		login("rita@mober.test", "x".repeat(100)).andExpect(status().isUnauthorized());
	}

	@Test
	void forgedAndExpiredTokensAreRejected() throws Exception {
		register("eva@mober.test", PASSWORD).andExpect(status().isCreated());
		register("alvo@mober.test", PASSWORD).andExpect(status().isCreated());
		String token = JsonPath.read(login("eva@mober.test", PASSWORD)
				.andReturn().getResponse().getContentAsString(), "$.token");
		profile(token).andExpect(status().isOk());

		// Payload trocado pelo de outra conta, mantendo a assinatura original
		String[] parts = token.split("\\.");
		String forgedPayload = Base64.getUrlEncoder().withoutPadding().encodeToString(
				"{\"sub\":\"%d\",\"exp\":%d}"
						.formatted(idOf("alvo@mober.test"), Instant.now().plusSeconds(600).getEpochSecond())
						.getBytes());
		profile(parts[0] + "." + forgedPayload + "." + parts[2]).andExpect(status().isUnauthorized());

		// Assinatura verdadeira, mas já expirado
		JwtClaimsSet expired = JwtClaimsSet.builder()
				.subject(String.valueOf(idOf("eva@mober.test")))
				.issuedAt(Instant.now().minusSeconds(7200))
				.expiresAt(Instant.now().minusSeconds(3600))
				.build();
		profile(jwtEncoder
				.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), expired))
				.getTokenValue())
				.andExpect(status().isUnauthorized());
	}

	private ResultActions register(String email, String password) throws Exception {
		return mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON).content("""
				{"name":"Estafeta","email":"%s","password":"%s"}""".formatted(email, password)));
	}

	private ResultActions login(String email, String password) throws Exception {
		return mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON).content("""
				{"email":"%s","password":"%s"}""".formatted(email, password)));
	}

	private ResultActions profile(String token) throws Exception {
		return mvc.perform(get("/api/users/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + token));
	}

	private long idOf(String email) {
		return users.findByEmail(email).orElseThrow().getId();
	}
}
