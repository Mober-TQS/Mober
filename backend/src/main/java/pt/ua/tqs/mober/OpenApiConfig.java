package pt.ua.tqs.mober;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityScheme;

/** Configuração da especificação OpenAPI e do esquema de autenticação Bearer JWT para o Swagger UI. */
@Configuration
public class OpenApiConfig {

	public static final String BEARER_AUTH = "bearerAuth";

	@Bean
	OpenAPI moberOpenAPI() {
		return new OpenAPI()
				.info(new Info()
						.title("Möber API")
						.version("0.0.1")
						.description("API da plataforma de mobilidade suave Möber."))
				.components(new Components().addSecuritySchemes(BEARER_AUTH,
						new SecurityScheme()
								.type(SecurityScheme.Type.HTTP)
								.scheme("bearer")
								.bearerFormat("JWT")));
	}
}
