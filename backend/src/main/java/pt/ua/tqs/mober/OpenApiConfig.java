package pt.ua.tqs.mober;

import java.util.Set;

import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.MediaType;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.IntegerSchema;
import io.swagger.v3.oas.models.media.ObjectSchema;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.media.StringSchema;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.responses.ApiResponses;
import io.swagger.v3.oas.models.security.SecurityScheme;

/** Configuração da especificação OpenAPI e do esquema de autenticação Bearer JWT para o Swagger UI. */
@Configuration
public class OpenApiConfig {

	public static final String BEARER_AUTH = "bearerAuth";

	static final String PROBLEM = "ProblemDetail";

	/**
	 * As rotas protegidas abertas a qualquer perfil (ver {@code SecurityConfig}): só podem responder 401, nunca 403.
	 * As outras exigem um perfil e respondem 403 às restantes contas.
	 */
	private static final Set<String> ANY_ROLE = Set.of("get /api/users/me", "get /api/pricing",
			"get /api/hubs/availability", "get /api/hubs/availability/replacements", "post /api/auth/refresh");

	@Bean
	OpenAPI moberOpenAPI() {
		return new OpenAPI()
				.info(new Info()
						.title("Möber API")
						.version("0.0.1")
						.description("API da Möber, plataforma Fleet-as-a-Service de bicicletas elétricas para estafetas de entregas urbanas. "
								+ "As rotas protegidas exigem um token JWT obtido em /api/auth/login. "
								+ "Os erros seguem o formato application/problem+json (RFC 9457)."))
				.components(new Components()
						.addSecuritySchemes(BEARER_AUTH, new SecurityScheme()
								.type(SecurityScheme.Type.HTTP)
								.scheme("bearer")
								.bearerFormat("JWT"))
						.addSchemas(PROBLEM, problemSchema()));
	}

	/**
	 * Completa as respostas que as anotações não descrevem bem: os erros passam a mostrar o {@code ProblemDetail}
	 * em vez do corpo de sucesso, o 204 fica sem corpo, as respostas JSON deixam de aparecer como {@code *}{@code /*}
	 * as rotas com parâmetros ou corpo documentam o 400 e as protegidas o 401 e, quando exigem um perfil, o 403.
	 */
	@Bean
	OpenApiCustomizer problemResponses() {
		return openApi -> openApi.getPaths().forEach((path, item) -> item.readOperationsMap().forEach((method, operation) -> {
			ApiResponses responses = operation.getResponses();
			responses.forEach((code, response) -> describe(code, response));
			// Um id ou enum mal formado, um cabeçalho ou corpo inválido: o Spring responde 400 antes do controlador
			boolean hasInput = operation.getRequestBody() != null
					|| (operation.getParameters() != null && !operation.getParameters().isEmpty());
			if (hasInput) {
				responses.putIfAbsent("400", problem("Parâmetros ou corpo do pedido inválidos."));
			}
			if (isSecured(operation)) {
				responses.putIfAbsent("401", problem("Sem token, ou token inválido ou expirado."));
				if (!ANY_ROLE.contains(method.name().toLowerCase() + " " + path)) {
					responses.putIfAbsent("403", problem("O perfil da conta não tem acesso a esta operação."));
				}
			}
		}));
	}

	private static void describe(String code, ApiResponse response) {
		if (code.startsWith("4") || code.startsWith("5")) {
			response.setContent(problemContent());
		} else if ("204".equals(code)) {
			response.setContent(null);
		} else if (response.getContent() != null && response.getContent().containsKey("*/*")) {
			var body = response.getContent().remove("*/*");
			response.getContent().addMediaType(MediaType.APPLICATION_JSON_VALUE, body);
		}
	}

	private static boolean isSecured(Operation operation) {
		return operation.getSecurity() != null && !operation.getSecurity().isEmpty();
	}

	private static ApiResponse problem(String description) {
		return new ApiResponse().description(description).content(problemContent());
	}

	private static Content problemContent() {
		return new Content().addMediaType(MediaType.APPLICATION_PROBLEM_JSON_VALUE,
				new io.swagger.v3.oas.models.media.MediaType().schema(new Schema<>().$ref("#/components/schemas/" + PROBLEM)));
	}

	@SuppressWarnings("rawtypes")
	private static Schema problemSchema() {
		return new ObjectSchema()
				.description("Erro no formato RFC 9457")
				.addProperty("type", new StringSchema().description("URI do tipo de erro; about:blank quando não há um específico"))
				.addProperty("title", new StringSchema().description("Resumo do código HTTP"))
				.addProperty("status", new IntegerSchema().description("Código HTTP"))
				.addProperty("detail", new StringSchema().description("Explicação do erro, em português, para mostrar ao utilizador"))
				.addProperty("instance", new StringSchema().description("Caminho do pedido que falhou"))
				.addProperty("code", new StringSchema().description("Código do motivo, em alguns conflitos (por exemplo RIDE_ALREADY_OPEN)"));
	}
}
