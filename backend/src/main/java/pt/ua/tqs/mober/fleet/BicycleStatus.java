package pt.ua.tqs.mober.fleet;

/** Estado operacional da bicicleta (ver docs/base_de_dados/estados-bicicleta). */
public enum BicycleStatus {
	DISPONIVEL, RESERVADA, EM_USO, SUSPEITA_AVARIA, MANUTENCAO, RETIRADA;

	public boolean canTransitionTo(BicycleStatus target) {
		return false;
	}
}
