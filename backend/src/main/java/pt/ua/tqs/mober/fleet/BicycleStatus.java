package pt.ua.tqs.mober.fleet;

import java.util.EnumSet;
import java.util.Set;

/**
 * Estado operacional da bicicleta (ver docs/base_de_dados/estados-bicicleta).
 * É o único sítio onde as transições são definidas: os serviços perguntam aqui antes de mudar o estado.
 */
public enum BicycleStatus {
	DISPONIVEL, RESERVADA, EM_USO, SUSPEITA_AVARIA, MANUTENCAO, RETIRADA;

	public boolean canTransitionTo(BicycleStatus target) {
		return allowedTargets().contains(target);
	}

	private Set<BicycleStatus> allowedTargets() {
		return switch (this) {
			case DISPONIVEL -> EnumSet.of(RESERVADA, EM_USO, MANUTENCAO, RETIRADA);
			case RESERVADA -> EnumSet.of(DISPONIVEL, EM_USO);
			case EM_USO -> EnumSet.of(DISPONIVEL, SUSPEITA_AVARIA, MANUTENCAO);
			case SUSPEITA_AVARIA -> EnumSet.of(MANUTENCAO);
			case MANUTENCAO -> EnumSet.of(DISPONIVEL, RETIRADA);
			case RETIRADA -> EnumSet.noneOf(BicycleStatus.class);
		};
	}
}
