package pt.ua.tqs.mober;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Valida que os endpoints de observabilidade (Actuator/Prometheus) estão acessíveis e protegidos corretamente. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestDatabaseConfig.class)
class ObservabilityIT {

	@Autowired
	MockMvc mvc;

	@Test
	void healthAndPrometheusEndpointsArePublicAndExposeMetrics() throws Exception {
		mvc.perform(get("/api/status")).andExpect(status().isOk());

		mvc.perform(get("/actuator/health"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.status").value("UP"));

		mvc.perform(get("/actuator/prometheus"))
				.andExpect(status().isOk())
				.andExpect(content().string(containsString("jvm_memory_used_bytes")))
				.andExpect(content().string(containsString("http_server_requests_seconds")));
	}

	@Test
	void otherActuatorEndpointsRemainProtected() throws Exception {
		mvc.perform(get("/actuator/metrics"))
				.andExpect(status().isUnauthorized());
	}
}
