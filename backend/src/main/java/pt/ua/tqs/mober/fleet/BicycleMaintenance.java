package pt.ua.tqs.mober.fleet;

import java.time.Instant;
import java.util.Optional;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import pt.ua.tqs.mober.user.UserRepository;

/** O que a gestão de tickets pode fazer às bicicletas e viagens, sem expor as entidades fora da frota. */
@Component
public class BicycleMaintenance {

	private final BicycleRepository bicycles;

	private final RideRepository rides;
	private final UserRepository users;

	BicycleMaintenance(BicycleRepository bicycles, RideRepository rides, UserRepository users) {
		this.bicycles = bicycles;
		this.rides = rides;
		this.users = users;
	}

	/** Bloqueia a bicicleta até ao fim da transação de quem chama, que por isso tem de existir. */
	@Transactional(propagation = Propagation.MANDATORY)
	public Optional<Bicycle> lock(String fleetId) {
		return bicycles.findByFleetIdForUpdate(fleetId);
	}

	/**
	 * Termina a viagem aberta do estafeta por causa de uma avaria: a bicicleta fica {@code SUSPEITA_AVARIA}, onde
	 * estiver, e deixa de poder ser reservada (BR-EST08-07). Devolve-a, ou nada se o estafeta não tiver uma viagem
	 * aberta.
	 *
	 * <p>Bloqueia o estafeta e depois a bicicleta, pela mesma ordem da reserva e do levantamento: dois reportes
	 * simultâneos são tratados um a um e o segundo já não encontra a viagem.
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public Optional<Bicycle> endRideForFault(Long courierId, Instant when) {
		users.findByIdForUpdate(courierId);
		return rides.findActiveBicycleFleetId(courierId).map(fleetId -> {
			Bicycle bicycle = bicycles.findByFleetIdForUpdate(fleetId).orElseThrow();
			rides.findByActiveUserId(courierId).orElseThrow().end(when);
			bicycle.setStatus(BicycleStatus.SUSPEITA_AVARIA);
			blockForFault(bicycle);
			return bicycle;
		});
	}

	/**
	 * Impede novas reservas e levantamentos. A bicicleta, que já deve estar bloqueada com {@link #lock}, mantém o
	 * estado e o hub, para o operador saber onde a encontrar.
	 */
	public void blockForFault(Bicycle bicycle) {
		bicycle.setFaultBlocked(true);
	}
}
