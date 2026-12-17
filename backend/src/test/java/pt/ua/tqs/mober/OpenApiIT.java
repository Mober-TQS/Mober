package pt.ua.tqs.mober;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;

import com.jayway.jsonpath.JsonPath;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.endsWith;
import static org.hamcrest.Matchers.everyItem;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.isEmptyOrNullString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.params.provider.Arguments.arguments;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Import(TestDatabaseConfig.class)
class OpenApiIT {

	@Autowired
	MockMvc mvc;

	@Test
	void openApiSpecExposesEndpointsAndBearerSchemeWithoutAuth() throws Exception {
		mvc.perform(get("/v3/api-docs"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.info.title").value("Möber API"))
				.andExpect(jsonPath("$.components.securitySchemes.bearerAuth.scheme").value("bearer"))
				.andExpect(jsonPath("$.paths['/api/status']").exists())
				.andExpect(jsonPath("$.paths['/api/auth/login']").exists())
				.andExpect(jsonPath("$.paths['/api/auth/register']").exists())
				.andExpect(jsonPath("$.paths['/api/auth/refresh']").exists())
				.andExpect(jsonPath("$.paths['/api/users/me']").exists())
				.andExpect(jsonPath("$.paths['/api/users']").exists())
				.andExpect(jsonPath("$.paths['/api/users/{id}']").exists())
				.andExpect(jsonPath("$.paths['/api/pricing'].get").exists())
				.andExpect(jsonPath("$.paths['/api/pricing'].put").exists());
	}

	/** Cada operação da API, por método e caminho: uma rota nova ou removida tem de passar por aqui. */
	static Stream<Arguments> operations() {
		return Stream.of(
				arguments("get", "/api/status", "Estado da plataforma"),
				arguments("post", "/api/auth/login", "Autenticação"),
				arguments("post", "/api/auth/register", "Autenticação"),
				arguments("post", "/api/auth/refresh", "Autenticação"),
				arguments("get", "/api/users/me", "Utilizadores"),
				arguments("get", "/api/users", "Utilizadores"),
				arguments("post", "/api/users", "Utilizadores"),
				arguments("patch", "/api/users/{id}", "Utilizadores"),
				arguments("get", "/api/pricing", "Tarifas"),
				arguments("put", "/api/pricing", "Tarifas"),
				arguments("get", "/api/admin/dashboard", "Painel do administrador"),
				arguments("get", "/api/hubs", "Hubs"),
				arguments("post", "/api/hubs", "Hubs"),
				arguments("get", "/api/hubs/availability", "Hubs"),
				arguments("get", "/api/hubs/availability/replacements", "Hubs"),
				arguments("get", "/api/bicycles", "Bicicletas"),
				arguments("post", "/api/bicycles", "Bicicletas"),
				arguments("patch", "/api/bicycles/{fleetId}/status", "Bicicletas"),
				arguments("patch", "/api/bicycles/{fleetId}/hub", "Bicicletas"),
				arguments("patch", "/api/bicycles/{fleetId}/battery", "Bicicletas"),
				arguments("post", "/api/reservations", "Reservas"),
				arguments("get", "/api/reservations/me/active", "Reservas"),
				arguments("post", "/api/rides/pickups", "Viagens"),
				arguments("get", "/api/rides/pickups/{requestId}", "Viagens"),
				arguments("get", "/api/rides/me", "Viagens"),
				arguments("get", "/api/rides/me/active", "Viagens"),
				arguments("post", "/api/rides/me/lock", "Viagens"),
				arguments("post", "/api/rides/me/unlock", "Viagens"),
				arguments("post", "/api/rides/me/return", "Viagens"),
				arguments("post", "/api/rides/me/payment/retry", "Viagens"),
				arguments("get", "/api/payments/me", "Pagamentos"),
				arguments("get", "/api/pickup-reviews", "Revisão de levantamentos"),
				arguments("post", "/api/pickup-reviews/{requestId}/confirm-secured", "Revisão de levantamentos"),
				arguments("post", "/api/fault-reports", "Avarias"),
				arguments("get", "/api/tickets", "Tickets"),
				arguments("post", "/api/tickets", "Tickets"),
				arguments("patch", "/api/tickets/{id}/assignee", "Tickets"),
				arguments("patch", "/api/tickets/{id}/claim", "Tickets"),
				arguments("patch", "/api/tickets/{id}/close", "Tickets"));
	}

	/** Só as rotas públicas dispensam o token; as outras pedem-no, para o "Try it out" do Swagger UI o enviar. */
	private static final Set<String> PUBLIC = Set.of("get /api/status", "post /api/auth/login", "post /api/auth/register");

	@ParameterizedTest(name = "{0} {1}")
	@MethodSource("operations")
	void everyOperationIsDocumentedWithItsTagSummaryAndSecurity(String method, String path, String tag) throws Exception {
		String operation = "$.paths['" + path + "']." + method;
		var result = mvc.perform(get("/v3/api-docs"))
				.andExpect(jsonPath(operation).exists())
				.andExpect(jsonPath(operation + ".tags", contains(tag)))
				.andExpect(jsonPath(operation + ".summary").isNotEmpty())
				.andExpect(jsonPath(operation + ".description").isNotEmpty())
				.andExpect(jsonPath(operation + ".responses.*.description", everyItem(not(isEmptyOrNullString()))));
		if (PUBLIC.contains(method + " " + path)) {
			result.andExpect(jsonPath(operation + ".security").doesNotExist());
		} else {
			result.andExpect(jsonPath(operation + ".security[0].bearerAuth").exists());
		}
	}

	@Test
	void theSpecListsExactlyTheDocumentedOperations() throws Exception {
		long documented = operations().count();

		mvc.perform(get("/v3/api-docs"))
				.andExpect(jsonPath("$.paths.*.*", hasSize((int) documented)))
				// Sem grupos com o nome técnico do controller, que o springdoc cria quando falta a @Tag
				.andExpect(jsonPath("$.tags[*].name", everyItem(not(endsWith("-controller")))))
				.andExpect(jsonPath("$.paths.*.*.tags[*]", everyItem(not(endsWith("-controller")))))
				// As tags usadas em mais de um controller aparecem uma só vez, com a descrição
				.andExpect(jsonPath("$.tags[?(@.name == 'Utilizadores')].description", hasSize(1)))
				.andExpect(jsonPath("$.tags[?(@.name == 'Hubs')].description", hasSize(1)))
				.andExpect(jsonPath("$.tags[?(@.name == 'Viagens')].description", hasSize(1)));
	}

	/** O levantamento antigo (POST /api/rides) e as consultas por identificador saíram: nada fica obsoleto. */
	@Test
	void noOperationIsDeprecatedOrLeftBehind() throws Exception {
		mvc.perform(get("/v3/api-docs"))
				.andExpect(jsonPath("$.paths.*.*.deprecated", empty()))
				.andExpect(jsonPath("$.paths['/api/rides']").doesNotExist())
				.andExpect(jsonPath("$.paths['/api/hubs/{identifier}']").doesNotExist())
				.andExpect(jsonPath("$.paths['/api/bicycles/{fleetId}']").doesNotExist());
	}

	/** Cada parâmetro, corpo e campo explica-se a si próprio; os erros mostram o ProblemDetail e não o corpo de sucesso. */
	@Test
	@SuppressWarnings("unchecked")
	void everyParameterSchemaAndErrorIsDescribed() throws Exception {
		String spec = mvc.perform(get("/v3/api-docs")).andReturn().getResponse().getContentAsString();
		var document = JsonPath.parse(spec);

		List<Map<String, Object>> parameters = document.read("$.paths.*.*.parameters[*]");
		assertThat(parameters).allSatisfy(parameter -> assertThat(parameter.get("description"))
				.as("descrição do parâmetro %s", parameter.get("name")).asString().isNotBlank());

		Map<String, Map<String, Object>> schemas = document.read("$.components.schemas");
		assertThat(schemas).allSatisfy((name, schema) -> {
			assertThat(schema.get("description")).as("descrição do schema %s", name).asString().isNotBlank();
			var properties = (Map<String, Map<String, Object>>) schema.getOrDefault("properties", Map.of());
			assertThat(properties).allSatisfy((field, property) -> assertThat(property.get("description"))
					.as("descrição do campo %s.%s", name, field).asString().isNotBlank());
		});

		List<Map<String, Map<String, Object>>> responses = document.read("$.paths.*.*.responses");
		var errors = responses.stream().flatMap(byCode -> byCode.entrySet().stream())
				.filter(response -> response.getKey().matches("[45]\\d\\d")).toList();
		assertThat(errors).isNotEmpty().allSatisfy(error -> assertThat(JsonPath.parse(error.getValue())
				.<List<String>>read("$.content.*.schema['$ref']")).as("corpo do erro %s", error.getKey())
				.containsExactly("#/components/schemas/ProblemDetail"));
	}

	/** Dois records com o mesmo nome simples apareciam com um só schema, e um deles errado. */
	@Test
	void hubsAreListedWithTheirOccupancy() throws Exception {
		mvc.perform(get("/v3/api-docs"))
				.andExpect(jsonPath("$.paths['/api/hubs'].get.responses.200.content['application/json'].schema.items.$ref")
						.value("#/components/schemas/HubView"))
				.andExpect(jsonPath("$.components.schemas.HubView.properties.freeSlots").exists())
				.andExpect(jsonPath("$.components.schemas.ReservationHub.properties.identifier").exists());
	}

	@Test
	void swaggerUiIsAccessibleWithoutAuth() throws Exception {
		mvc.perform(get("/swagger-ui.html"))
				.andExpect(status().is3xxRedirection());

		mvc.perform(get("/swagger-ui/index.html"))
				.andExpect(status().isOk());
	}
}
