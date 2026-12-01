package pt.ua.tqs.mober;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;

import pt.ua.tqs.mober.user.SecurityConfig;
import pt.ua.tqs.mober.user.UserRepository;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// Importa as regras de segurança reais, para confirmar que o estado continua público
@WebMvcTest(StatusController.class)
@Import(SecurityConfig.class)
class StatusEndpointTest {

	@MockitoBean
	UserRepository users; // exigido pela configuração de segurança; não é usado neste pedido

	@Autowired
	MockMvc mvc;

	@Test
	void statusEndpointReturnsOk() throws Exception {
		mvc.perform(get("/api/status"))
				.andExpect(status().isOk())
				.andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
				.andExpect(content().json("{\"status\":\"ok\"}", JsonCompareMode.STRICT));
	}
}
