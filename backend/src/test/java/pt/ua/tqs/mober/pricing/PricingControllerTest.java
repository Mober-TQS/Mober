package pt.ua.tqs.mober.pricing;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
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
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import pt.ua.tqs.mober.user.Role;
import pt.ua.tqs.mober.user.SecurityConfig;
import pt.ua.tqs.mober.user.User;
import pt.ua.tqs.mober.user.UserRepository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Contrato HTTP das tarifas (camada web apenas), com a segurança real ({@link SecurityConfig}) e o
 * {@link PricingService} substituído por um mock.
 */
@WebMvcTest(PricingController.class)
@Import({ SecurityConfig.class, PricingControllerTest.OtherController.class })
class PricingControllerTest {

	/** Faz as vezes de um controlador de outro módulo que confirma os valores (BR-ADM04-06). */
	@RestController
	static class OtherController {

		@GetMapping("/api/test/price-changed")
		void confirm() {
			throw new PriceChanged(pricing("12.00", "0.095"));
		}
	}

	@Autowired
	MockMvc mvc;

	@Autowired
	JwtEncoder jwtEncoder;

	@MockitoBean
	PricingService service;

	@MockitoBean
	UserRepository users;

	@BeforeEach
	void givenAccounts() {
		for (Role role : Role.values()) {
			User user = new User("Conta", role.name().toLowerCase() + "@mober.test", "hash", role);
			when(users.findById(idOf(role))).thenReturn(Optional.of(user));
		}
	}

	// ---- consulta e permissões (BR-ADM04-04) ----

	@ParameterizedTest
	@EnumSource(Role.class)
	void anyAccountReadsTheCurrentValues(Role role) throws Exception {
		when(service.current()).thenReturn(pricing("10.00", "0.07"));

		send(role, get("/api/pricing"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.depositAmount").value(10.00))
				.andExpect(jsonPath("$.pricePerKm").value(0.07));
	}

	@Test
	void withoutATokenNothingIsReadOrChanged() throws Exception {
		mvc.perform(get("/api/pricing")).andExpect(status().isUnauthorized());
		mvc.perform(put("/api/pricing").contentType(MediaType.APPLICATION_JSON)
				.content(body("\"20\"", "\"0.10\""))).andExpect(status().isUnauthorized());

		verifyNoInteractions(service);
	}

	@ParameterizedTest
	@EnumSource(value = Role.class, names = { "COURIER", "OPERATOR" })
	void onlyTheAdministratorChangesTheValues(Role role) throws Exception {
		update(role, body("\"20\"", "\"0.10\"")).andExpect(status().isForbidden());

		verifyNoInteractions(service);
	}

	// ---- alteração ----

	/** Os valores aceites chegam ao serviço e à resposta com 2 e 3 casas, nunca em notação científica. */
	@ParameterizedTest
	@CsvSource(delimiter = '|', textBlock = """
			12.50     | 0.070    | 12.50 | 0.070
			"12.50"   | "0.095"  | 12.50 | 0.095
			20        | "0.001"  | 20.00 | 0.001
			1e2       | "1e1"    | 100.00 | 10.000
			""")
	void theAdministratorChangesTheValuesWithNumbersOrText(String deposit, String price, String expectedDeposit,
			String expectedPrice) throws Exception {
		when(service.update(any(), eq(idOf(Role.ADMIN)))).thenAnswer(call -> call.getArgument(0));

		update(Role.ADMIN, body(deposit, price))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.depositAmount").value(Double.valueOf(expectedDeposit)))
				.andExpect(jsonPath("$.pricePerKm").value(Double.valueOf(expectedPrice)))
				.andExpect(content().string(containsString(
						"\"depositAmount\":%s,\"pricePerKm\":%s".formatted(expectedDeposit, expectedPrice))));

		ArgumentCaptor<Pricing> saved = ArgumentCaptor.forClass(Pricing.class);
		verify(service).update(saved.capture(), eq(idOf(Role.ADMIN)));
		assertThat(saved.getValue().depositAmount().toPlainString()).isEqualTo(expectedDeposit);
		assertThat(saved.getValue().pricePerKm().toPlainString()).isEqualTo(expectedPrice);
	}

	// ---- recusas (BR-ADM04-01) ----

	@ParameterizedTest
	@CsvSource(delimiter = '|', textBlock = """
			"1.000" | "0.07"   | caução
			1.000   | 0.07     | caução
			0       | 0.07     | caução
			10      | -0.07    | preço por quilómetro
			10      | "0.0950" | preço por quilómetro
			null    | 0.07     | caução
			10      | ""       | preço por quilómetro
			""")
	void anInvalidValueIsAnswered400InPortuguese(String deposit, String price, String field) throws Exception {
		update(Role.ADMIN, body(deposit, price))
				.andExpect(status().isBadRequest())
				.andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
				.andExpect(jsonPath("$.detail").value(containsString(field)));

		verifyNoInteractions(service);
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', textBlock = """
			{"pricePerKm":0.07}  | caução
			{"depositAmount":10} | preço por quilómetro
			{}                   | caução
			""")
	void aMissingFieldIsAnswered400(String body, String field) throws Exception {
		update(Role.ADMIN, body)
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.detail").value(containsString(field)));

		verifyNoInteractions(service);
	}

	@ParameterizedTest
	@ValueSource(strings = { "", "isto não é JSON", "{\"depositAmount\":10", "[]", "null",
			"{\"depositAmount\":\"10,00\",\"pricePerKm\":0.07}", "{\"depositAmount\":true,\"pricePerKm\":0.07}" })
	void anUnreadableBodyIsAnswered400InPortuguese(String body) throws Exception {
		update(Role.ADMIN, body)
				.andExpect(status().isBadRequest())
				.andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
				.andExpect(jsonPath("$.detail").value(containsString("Pedido ilegível")));

		verifyNoInteractions(service);
	}

	// ---- valores que mudaram (BR-ADM04-06) ----

	@Test
	void changedValuesAreAnswered409InAnyController() throws Exception {
		send(Role.COURIER, get("/api/test/price-changed"))
				.andExpect(status().isConflict())
				.andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
				.andExpect(jsonPath("$.code").value("PRICE_CHANGED"))
				.andExpect(jsonPath("$.detail").value(containsString("12,00 €")))
				.andExpect(jsonPath("$.detail").value(containsString("0,095 €/km")));
	}

	private static Pricing pricing(String deposit, String price) {
		return new Pricing(new BigDecimal(deposit), new BigDecimal(price));
	}

	/** Os valores entram tal como são escritos: com aspas são texto, sem aspas são números JSON. */
	private static String body(String deposit, String price) {
		return "{\"depositAmount\":%s,\"pricePerKm\":%s}".formatted(deposit, price);
	}

	private ResultActions update(Role role, String body) throws Exception {
		return send(role, put("/api/pricing").contentType(MediaType.APPLICATION_JSON).content(body));
	}

	private ResultActions send(Role role, MockHttpServletRequestBuilder request) throws Exception {
		Instant now = Instant.now();
		String token = jwtEncoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(),
				JwtClaimsSet.builder().subject(String.valueOf(idOf(role))).issuedAt(now)
						.expiresAt(now.plusSeconds(60)).build()))
				.getTokenValue();
		return mvc.perform(request.header(HttpHeaders.AUTHORIZATION, "Bearer " + token));
	}

	private static long idOf(Role role) {
		return role.ordinal() + 1;
	}
}
