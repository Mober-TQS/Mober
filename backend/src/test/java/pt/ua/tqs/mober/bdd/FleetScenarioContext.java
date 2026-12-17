package pt.ua.tqs.mober.bdd;

import java.io.UnsupportedEncodingException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.stereotype.Component;

import com.jayway.jsonpath.JsonPath;

import io.cucumber.spring.ScenarioScope;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Estado partilhado pelos passos da frota durante um cenário: os tokens de quem iniciou sessão e a última resposta
 * da API. O Cucumber cria uma instância nova por cenário, por isso nada passa de um cenário para o seguinte.
 */
@Component
@ScenarioScope
public class FleetScenarioContext {

	private final Map<String, String> tokens = new HashMap<>();
	private MockHttpServletResponse lastResponse;

	void rememberToken(String email, String token) {
		tokens.put(email, token);
	}

	String tokenOf(String email) {
		assertThat(tokens).as("sessão iniciada por %s", email).containsKey(email);
		return tokens.get(email);
	}

	boolean hasToken(String email) {
		return tokens.containsKey(email);
	}

	void rememberResponse(MockHttpServletResponse response) {
		this.lastResponse = response;
	}

	int lastStatus() {
		assertThat(lastResponse).as("nenhum pedido foi feito neste cenário").isNotNull();
		return lastResponse.getStatus();
	}

	/**
	 * A API só lista hubs e bicicletas: a "consulta" de um deles é a listagem reduzida ao elemento cujo campo tem o
	 * valor dado, que passa a ser a última resposta. Os passos seguintes leem-no como se viesse sozinho.
	 */
	void keepOnlyListed(String field, String value) {
		if (lastStatus() != 200) return;
		List<Object> found = read("$[?(@." + field + " == '" + value + "')]");
		assertThat(found).as("elemento com %s = %s na listagem", field, value).hasSize(1);
		var single = new MockHttpServletResponse();
		single.setStatus(200);
		single.setContentType(MediaType.APPLICATION_JSON_VALUE);
		single.setCharacterEncoding(StandardCharsets.UTF_8.name());
		try {
			single.getWriter().write(JsonPath.parse(found.getFirst()).jsonString());
			single.getWriter().flush();
		} catch (java.io.IOException e) {
			throw new IllegalStateException(e);
		}
		lastResponse = single;
	}

	/** Lê um campo do corpo da última resposta, que tem de ter sido bem-sucedida. */
	<T> T read(String jsonPath) {
		assertThat(lastStatus()).as("código da última resposta").isBetween(200, 299);
		return readEvenOnError(jsonPath);
	}

	/** Lê um campo do corpo da última resposta, mesmo que seja um erro (o detalhe de um 409, por exemplo). */
	<T> T readEvenOnError(String jsonPath) {
		try {
			return JsonPath.read(lastResponse.getContentAsString(), jsonPath);
		} catch (UnsupportedEncodingException e) {
			throw new IllegalStateException(e);
		}
	}
}
