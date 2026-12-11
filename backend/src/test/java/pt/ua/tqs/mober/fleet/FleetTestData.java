package pt.ua.tqs.mober.fleet;

import java.math.BigDecimal;

import org.springframework.context.ApplicationContext;

/**
 * Prepara dados de teste que a API de administração não consegue produzir. Está neste pacote para usar os setters
 * da entidade, que são privados ao pacote; os testes de outros pacotes (por exemplo, os passos BDD) usam-no.
 */
public final class FleetTestData {

	private FleetTestData() {
	}

	/**
	 * Põe a bicicleta num estado que só os fluxos de reserva, viagem e avaria produzem. Uma bicicleta reservada
	 * continua no hub; em uso ou com suspeita de avaria já saiu dele.
	 */
	public static void putInStateOfAnotherFlow(BicycleRepository bicycles, String fleetId, BicycleStatus status) {
		Bicycle bicycle = bicycles.findByFleetId(fleetId).orElseThrow();
		bicycle.setStatus(status);
		if (status != BicycleStatus.RESERVADA) {
			bicycle.setCurrentHub(null);
		}
		bicycles.save(bicycle);
	}

	/** Dá bateria à bicicleta, que tem de estar num hub, e reserva-a e levanta-a pelos serviços reais. */
	public static void startRide(ApplicationContext context, Long courierId, String fleetId) {
		BicycleRepository bicycles = context.getBean(BicycleRepository.class);
		Bicycle bicycle = bicycles.findByFleetId(fleetId).orElseThrow();
		bicycle.setBatteryPercent(new BigDecimal("90"));
		bicycles.save(bicycle);
		context.getBean(ReservationService.class).create(courierId, fleetId);
		context.getBean(RideService.class).pickUp(courierId);
	}

	// Os erros que colocar uma bicicleta num hub pode dar; os construtores são privados ao pacote

	public static FleetException unknownHub() {
		return new FleetException.NotFound("Hub não encontrado");
	}

	public static FleetException missingHub() {
		return new FleetException.InvalidRequest("É obrigatório indicar o hub onde a bicicleta fica");
	}

	public static FleetException inactiveHub() {
		return new FleetException.HubInactive("O hub está inativo");
	}

	public static FleetException fullHub() {
		return new FleetException.HubFull("O hub não tem vagas livres");
	}

	/** Desativa o hub: a API de administração ainda não o permite. */
	public static void deactivateHub(HubRepository hubs, String identifier) {
		Hub hub = hubs.findByIdentifier(identifier).orElseThrow();
		hub.deactivate();
		hubs.save(hub);
	}
}
