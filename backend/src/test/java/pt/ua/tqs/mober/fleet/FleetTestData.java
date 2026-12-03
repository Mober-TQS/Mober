package pt.ua.tqs.mober.fleet;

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
}
