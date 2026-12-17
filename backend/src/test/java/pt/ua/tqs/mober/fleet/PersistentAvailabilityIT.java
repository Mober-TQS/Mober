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
	@Autowired BicycleRepository bikes;
	@Autowired JdbcTemplate jdbc;

	@AfterEach
	void removeFixtures() {
		jdbc.update("delete from bicycle where fleet_id like 'IT-%'");
		jdbc.update("delete from hub where name in ('Perto', 'Vazio', 'Inativo')");
		jdbc.update("delete from users where email = 'availability-it@mober.test'");
	}

	@Test
	void loginAndAvailabilityUsePersistedData() throws Exception {
		Hub near = hubs.save(AvailabilityFixtures.hub("Perto", number("0"), number("0"), 10, true));
		Hub empty = hubs.save(AvailabilityFixtures.hub("Vazio", number("1"), number("0"), 10, true));
		Hub inactive = hubs.save(AvailabilityFixtures.hub("Inativo", number("2"), number("0"), 10, false));

		Bicycle eligible = bikes.save(AvailabilityFixtures.bike("IT-75", near, BicycleStatus.DISPONIVEL, number("75"), false));
		bikes.save(AvailabilityFixtures.bike("IT-74", near, BicycleStatus.DISPONIVEL, number("74"), false));
		Bicycle fractional = bikes.save(AvailabilityFixtures.bike("IT-74-99", near, BicycleStatus.DISPONIVEL, number("74.99"), false));
		bikes.save(AvailabilityFixtures.bike("IT-UNKNOWN", near, BicycleStatus.DISPONIVEL, null, false));
		bikes.save(AvailabilityFixtures.bike("IT-FAULT", near, BicycleStatus.DISPONIVEL, number("100"), true));
		bikes.save(AvailabilityFixtures.bike("IT-RESERVED", near, BicycleStatus.RESERVADA, number("100"), false));
		bikes.save(AvailabilityFixtures.bike("IT-INACTIVE", inactive, BicycleStatus.DISPONIVEL, number("100"), false));
		bikes.save(AvailabilityFixtures.bike("IT-NO-HUB", null, BicycleStatus.DISPONIVEL, number("100"), false));
		assertThat(bikes.findById(fractional.getId()).orElseThrow().getBatteryPercent())
				.isEqualByComparingTo("74.99");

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
				.andExpect(jsonPath("$[0].identifier").value(near.getIdentifier()))
				.andExpect(jsonPath("$[0].availableCount").value(1))
				.andExpect(jsonPath("$[0].freeSlots").value(4))
				.andExpect(jsonPath("$[1].freeSlots").value(10))
				.andExpect(jsonPath("$[0].bikes[0].fleetId").value(eligible.getFleetId()))
				.andExpect(jsonPath("$[0].bikes[0].battery").value(75))
				.andExpect(jsonPath("$[0].distanceKm").value(0.0))
				.andExpect(jsonPath("$[1].name").value("Vazio"))
				.andExpect(jsonPath("$[1].bikes").isEmpty())
				.andExpect(jsonPath("$[1].distanceKm", closeTo(111.2, 0.1)));

		mvc.perform(get("/api/hubs/availability/replacements")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
				.param("latitude", "0").param("longitude", "0"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.length()").value(1))
				.andExpect(jsonPath("$[0].identifier").value(near.getIdentifier()))
				.andExpect(jsonPath("$[0].bikes[0].fleetId").value(eligible.getFleetId()));

		mvc.perform(get("/api/hubs/availability").header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
				.param("latitude", "91").param("longitude", "0"))
				.andExpect(status().isBadRequest());
	}

	private static BigDecimal number(String value) {
		return new BigDecimal(value);
	}
}
