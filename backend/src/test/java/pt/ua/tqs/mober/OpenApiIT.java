package pt.ua.tqs.mober;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;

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

	@Test
	void swaggerUiIsAccessibleWithoutAuth() throws Exception {
		mvc.perform(get("/swagger-ui.html"))
				.andExpect(status().is3xxRedirection());

		mvc.perform(get("/swagger-ui/index.html"))
				.andExpect(status().isOk());
	}
}
