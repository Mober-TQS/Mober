package pt.ua.tqs.mober.fleet;

import java.math.BigDecimal;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.AfterEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import com.jayway.jsonpath.JsonPath;

import pt.ua.tqs.mober.TestDatabaseConfig;

import static org.hamcrest.Matchers.closeTo;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Import(TestDatabaseConfig.class)
class PersistentAvailabilityIT {

	@Autowired MockMvc mvc;
	@Autowired HubRepository hubs;
	@Autowired BikeRepository bikes;
	@Autowired JdbcTemplate jdbc;

	@AfterEach
	void removeFixtures() {
		jdbc.update("delete from bikes where identificador_frota like 'IT-%'");
		jdbc.update("delete from hubs where nome in ('Perto', 'Vazio', 'Inativo')");
		jdbc.update("delete from users where email = 'availability-it@mober.test'");
	}

	@Test
	void databaseRejectsInvalidValues() {
		assertThatThrownBy(() -> jdbc.update("""
				insert into hubs (nome, latitude, longitude, capacidade, ativo)
				values ('Inválido', 91, 0, 1, true)
				""")).isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> jdbc.update("""
				insert into hubs (nome, latitude, longitude, capacidade, ativo)
				values ('Inválido', 0, 0, 0, true)
				""")).isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> jdbc.update("""
				insert into bikes (identificador_frota, estado_operacional, nivel_bateria, impedida_avaria)
				values ('IT-INVALID', 'DISPONIVEL', 101, false)
				""")).isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> jdbc.update("""
				insert into bikes (identificador_frota, estado_operacional, nivel_bateria, impedida_avaria)
				values ('IT-INVALID', 'INEXISTENTE', 75, false)
				""")).isInstanceOf(DataIntegrityViolationException.class);
	}

	@Test
	void loginAndAvailabilityUsePersistedData() throws Exception {
		Hub near = hubs.save(new Hub("Perto", number("0"), number("0"), 10, true));
		Hub empty = hubs.save(new Hub("Vazio", number("1"), number("0"), 10, true));
		Hub inactive = hubs.save(new Hub("Inativo", number("2"), number("0"), 10, false));

		Bike eligible = bikes.save(new Bike("IT-75", near, BikeState.DISPONIVEL, number("75"), false));
		bikes.save(new Bike("IT-74", near, BikeState.DISPONIVEL, number("74"), false));
		Bike fractional = bikes.save(new Bike("IT-74-995", near, BikeState.DISPONIVEL, number("74.995"), false));
		bikes.save(new Bike("IT-UNKNOWN", near, BikeState.DISPONIVEL, null, false));
		bikes.save(new Bike("IT-FAULT", near, BikeState.DISPONIVEL, number("100"), true));
		bikes.save(new Bike("IT-RESERVED", near, BikeState.RESERVADA, number("100"), false));
		bikes.save(new Bike("IT-INACTIVE", inactive, BikeState.DISPONIVEL, number("100"), false));
		bikes.save(new Bike("IT-NO-HUB", null, BikeState.DISPONIVEL, number("100"), false));
		assertThat(bikes.findById(fractional.getId()).orElseThrow().getNivelBateria())
				.isEqualByComparingTo("74.995");

		mvc.perform(get("/api/hubs/availability")).andExpect(status().isUnauthorized());
		mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON).content("""
				{"name":"Teste","email":"availability-it@mober.test","password":"password-teste"}
				""")).andExpect(status().isCreated());
		String login = mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON).content("""
				{"email":"availability-it@mober.test","password":"password-teste"}
				""")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
		String token = JsonPath.read(login, "$.token");

		mvc.perform(get("/api/hubs/availability")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
				.param("latitude", "0").param("longitude", "0"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.length()").value(2))
				.andExpect(jsonPath("$[0].name").value("Perto"))
				.andExpect(jsonPath("$[0].availableCount").value(1))
				.andExpect(jsonPath("$[0].bikes[0].id").value(eligible.getId()))
				.andExpect(jsonPath("$[0].bikes[0].battery").value(75))
				.andExpect(jsonPath("$[0].distanceKm").value(0.0))
				.andExpect(jsonPath("$[1].name").value("Vazio"))
				.andExpect(jsonPath("$[1].bikes").isEmpty())
				.andExpect(jsonPath("$[1].distanceKm", closeTo(111.2, 0.1)));

		mvc.perform(get("/api/hubs/availability").header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
				.param("latitude", "91").param("longitude", "0"))
				.andExpect(status().isBadRequest());
	}

	private static BigDecimal number(String value) {
		return new BigDecimal(value);
	}
}
