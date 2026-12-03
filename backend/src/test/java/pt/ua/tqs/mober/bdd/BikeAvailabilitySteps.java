package pt.ua.tqs.mober.bdd;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import io.cucumber.java.pt.Dado;
import io.cucumber.java.pt.Então;
import io.cucumber.java.pt.Quando;
import pt.ua.tqs.mober.availability.BikeEligibility;
import pt.ua.tqs.mober.availability.HubAvailabilityService;

import static org.assertj.core.api.Assertions.assertThat;

/** Dados provisórios em memória: estes cenários ainda não testam a API nem a base de dados. */
public class BikeAvailabilitySteps {
	private record Bike(String hub, boolean activeHub, String state, boolean fault, BigDecimal battery) {
	}

	private final List<Bike> bikes = new ArrayList<>();
	private BigDecimal minimum;
	private String activeHub;
	private List<HubAvailabilityService.AvailableBike> result;
	private Bike selectedBike;
	private boolean eligible;

	@Dado("que o mínimo de bateria configurado é {int}%")
	public void minimumBattery(int value) {
		minimum = BigDecimal.valueOf(value);
	}

	@Dado("que existe um posto ativo chamado {string}")
	public void activeHub(String name) {
		activeHub = name;
	}

	@Dado("que o posto {string} tem uma bicicleta disponível sem impedimento e com bateria de {int}%")
	public void availableBike(String hub, int battery) {
		addBike(hub, "DISPONIVEL", false, BigDecimal.valueOf(battery));
	}

	@Dado("que o posto {string} tem uma bicicleta disponível sem impedimento e com bateria desconhecida")
	public void unknownBattery(String hub) {
		addBike(hub, "DISPONIVEL", false, null);
	}

	@Dado("que o posto {string} tem uma bicicleta no estado {string} sem impedimento e com bateria de {int}%")
	public void bikeWithState(String hub, String state, int battery) {
		addBike(hub, state, false, BigDecimal.valueOf(battery));
	}

	@Dado("que o posto {string} tem uma bicicleta disponível com impedimento por avaria e bateria de {int}%")
	public void blockedBike(String hub, int battery) {
		addBike(hub, "DISPONIVEL", true, BigDecimal.valueOf(battery));
	}

	@Dado("que existe uma bicicleta disponível sem impedimento, com bateria de {int}% e sem posto")
	public void bikeWithoutHub(int battery) {
		addBike(null, "DISPONIVEL", false, BigDecimal.valueOf(battery));
	}

	@Dado("que existe um posto inativo chamado {string} com uma bicicleta disponível sem impedimento e bateria de {int}%")
	public void inactiveHub(String hub, int battery) {
		addBike(hub, "DISPONIVEL", false, BigDecimal.valueOf(battery));
		selectedBike = bikes.get(bikes.size() - 1);
	}

	@Quando("consulto as bicicletas do posto {string}")
	public void consultHub(String hub) {
		assertThat(hub).isEqualTo(activeHub);
		var source = new HubAvailabilityService.Source() {
			public List<HubAvailabilityService.Hub> findHubs() {
				return List.of(new HubAvailabilityService.Hub(1, hub, BigDecimal.ZERO, BigDecimal.ZERO, true));
			}
			public List<HubAvailabilityService.Bike> findBikes() {
				var mapped = new ArrayList<HubAvailabilityService.Bike>();
				for (int i = 0; i < bikes.size(); i++) {
					Bike bike = bikes.get(i);
					mapped.add(new HubAvailabilityService.Bike(i, hub.equals(bike.hub()) ? 1L : null,
							bike.state(), bike.fault(), bike.battery()));
				}
				return mapped;
			}
		};
		result = new HubAvailabilityService(source, minimum).findAvailability().get(0).bikes();
	}

	@Quando("avalio a elegibilidade dessa bicicleta")
	public void evaluateSelectedBike() {
		eligible = isEligible(selectedBike);
	}

	@Então("o posto apresenta {int} bicicleta(s) elegível/elegíveis")
	public void count(int expected) {
		assertThat(result).hasSize(expected);
	}

	@Então("a bicicleta não é elegível")
	public void notEligible() {
		assertThat(eligible).isFalse();
	}

	@Então("a lista de bicicletas elegíveis apresenta a bateria de {int}%")
	public void batteryInResults(int battery) {
		assertThat(result).extracting(HubAvailabilityService.AvailableBike::battery)
				.containsExactly(BigDecimal.valueOf(battery));
	}

	private void addBike(String hub, String state, boolean fault, BigDecimal battery) {
		bikes.add(new Bike(hub, hub != null && hub.equals(activeHub), state, fault, battery));
	}

	private boolean isEligible(Bike bike) {
		return BikeEligibility.isEligible("DISPONIVEL".equals(bike.state()), bike.activeHub(),
				bike.fault(), bike.battery(), minimum);
	}
}
