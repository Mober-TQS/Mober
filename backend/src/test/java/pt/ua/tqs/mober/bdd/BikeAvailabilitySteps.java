package pt.ua.tqs.mober.bdd;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import com.jayway.jsonpath.JsonPath;

import io.cucumber.java.Before;
import io.cucumber.java.pt.Dado;
import io.cucumber.java.pt.Então;
import io.cucumber.java.pt.Quando;
import pt.ua.tqs.mober.fleet.Bicycle;
import pt.ua.tqs.mober.fleet.AvailabilityFixtures;
import pt.ua.tqs.mober.fleet.BicycleRepository;
import pt.ua.tqs.mober.fleet.BicycleStatus;
import pt.ua.tqs.mober.fleet.Hub;
import pt.ua.tqs.mober.fleet.HubRepository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Cenários de disponibilidade através da API autenticada e de PostgreSQL descartável. */
public class BikeAvailabilitySteps {

	@Autowired MockMvc mvc;
	@Autowired HubRepository hubs;
	@Autowired BicycleRepository bikes;
	@Value("${mober.fleet.min-battery-percent:75}") BigDecimal minimumBattery;

	private Hub activeHub;
	private int bikeNumber;
	private List<Map<String, Object>> results;
	private Map<String, Object> selectedHub;

	@Before("@REQ_SCRUM-37 or @REQ_SCRUM-116")
	public void clearFleet() {
		bikes.deleteAll();
		hubs.deleteAll();
	}

	@Dado("que o mínimo de bateria configurado é {int}%")
	public void minimumBattery(int value) {
		assertThat(minimumBattery).isEqualByComparingTo(BigDecimal.valueOf(value));
	}

	@Dado("que existe um posto ativo chamado {string}")
	public void activeHub(String name) {
		activeHub = hubs.save(AvailabilityFixtures.hub(name, BigDecimal.ZERO, BigDecimal.ZERO, 20, true));
	}

	@Dado("que existe um posto ativo chamado {string} com capacidade para {int} bicicletas")
	public void activeHubWithCapacity(String name, int capacity) {
		activeHub = hubs.save(AvailabilityFixtures.hub(name, BigDecimal.ZERO, BigDecimal.ZERO, capacity, true));
	}

	@Dado("que o posto {string} tem uma bicicleta disponível sem impedimento e com bateria de {int}%")
	public void availableBike(String hub, int battery) {
		addBike(hub, BicycleStatus.DISPONIVEL, false, BigDecimal.valueOf(battery));
	}

	@Dado("que o posto {string} tem uma bicicleta disponível sem impedimento e com bateria desconhecida")
	public void unknownBattery(String hub) {
		addBike(hub, BicycleStatus.DISPONIVEL, false, null);
	}

	@Dado("que o posto {string} tem uma bicicleta no estado {string} sem impedimento e com bateria de {int}%")
	public void bikeWithState(String hub, String state, int battery) {
		addBike(hub, BicycleStatus.valueOf(state), false, BigDecimal.valueOf(battery));
	}

	@Dado("que existe uma bicicleta no estado {string} e sem posto")
	public void bikeWithoutHubInState(String state) {
		addBike(null, BicycleStatus.valueOf(state), false, BigDecimal.valueOf(100));
	}

	@Dado("que o posto {string} tem uma bicicleta disponível com impedimento por avaria e bateria de {int}%")
	public void blockedBike(String hub, int battery) {
		addBike(hub, BicycleStatus.DISPONIVEL, true, BigDecimal.valueOf(battery));
	}

	@Dado("que existe uma bicicleta disponível sem impedimento, com bateria de {int}% e sem posto")
	public void bikeWithoutHub(int battery) {
		addBike(null, BicycleStatus.DISPONIVEL, false, BigDecimal.valueOf(battery));
	}

	@Dado("que existe um posto inativo chamado {string} com uma bicicleta disponível sem impedimento e bateria de {int}%")
	public void inactiveHub(String name, int battery) {
		Hub inactive = hubs.save(AvailabilityFixtures.hub(name, BigDecimal.ONE, BigDecimal.ONE, 10, false));
		bikes.save(AvailabilityFixtures.bike(nextId(), inactive, BicycleStatus.DISPONIVEL, BigDecimal.valueOf(battery), false));
	}

	@Quando("consulto as bicicletas do posto {string}")
	public void consultHub(String name) throws Exception {
		mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON).content("""
				{"name":"Estafeta","email":"bdd-availability@mober.test","password":"password-de-teste"}
				""")).andExpect(status().isCreated());
		String login = mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON).content("""
				{"email":"%s","password":"%s"}
				""".formatted("bdd-availability@mober.test", UserSteps.PASSWORD)))
				.andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
		String token = JsonPath.read(login, "$.token");
		String json = mvc.perform(get("/api/hubs/availability")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
				.andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
		results = JsonPath.read(json, "$");
		selectedHub = results.stream().filter(hub -> name.equals(hub.get("name"))).findFirst().orElseThrow();
	}

	@Então("o posto apresenta {int} bicicleta(s) elegível/elegíveis")
	public void count(int expected) {
		assertThat(selectedHub.get("availableCount")).isEqualTo(expected);
		assertThat((List<?>) selectedHub.get("bikes")).hasSize(expected);
	}

	@Então("o posto apresenta {int} vaga(s) para devolução")
	public void freeSlots(int expected) {
		assertThat(((Number) selectedHub.get("freeSlots")).longValue()).isEqualTo(expected);
	}

	@Então("o posto {string} não aparece na consulta")
	public void hubIsAbsent(String name) {
		assertThat(results).noneMatch(hub -> name.equals(hub.get("name")));
	}

	@Então("a lista de bicicletas elegíveis apresenta a bateria de {int}%")
	public void batteryInResults(int battery) {
		List<?> found = (List<?>) selectedHub.get("bikes");
		assertThat(found).hasSize(1);
		Map<?, ?> bike = (Map<?, ?>) found.get(0);
		assertThat(new BigDecimal(bike.get("battery").toString())).isEqualByComparingTo(BigDecimal.valueOf(battery));
	}

	private void addBike(String name, BicycleStatus state, boolean fault, BigDecimal battery) {
		if (name != null) {
			assertThat(activeHub.getName()).isEqualTo(name);
		}
		bikes.save(AvailabilityFixtures.bike(nextId(), name == null ? null : activeHub, state, battery, fault));
	}

	private String nextId() {
		return "BDD-" + ++bikeNumber;
	}
}
