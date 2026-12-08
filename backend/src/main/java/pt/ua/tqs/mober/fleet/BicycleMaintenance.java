package pt.ua.tqs.mober.fleet;

import java.util.Optional;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** O que a gestão de tickets pode fazer às bicicletas, sem expor os setters da entidade fora da frota. */
@Component
public class BicycleMaintenance {

	private final BicycleRepository bicycles;

	BicycleMaintenance(BicycleRepository bicycles) {
		this.bicycles = bicycles;
	}

	/** Bloqueia a bicicleta até ao fim da transação de quem chama, que por isso tem de existir. */
	@Transactional(propagation = Propagation.MANDATORY)
	public Optional<Bicycle> lock(String fleetId) {
		return bicycles.findByFleetIdForUpdate(fleetId);
	}

	/**
	 * Impede novas reservas e levantamentos. A bicicleta, que já deve estar bloqueada com {@link #lock}, mantém o
	 * estado e o hub, para o operador saber onde a encontrar.
	 */
	public void blockForFault(Bicycle bicycle) {
		bicycle.setFaultBlocked(true);
	}
}
