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

	/** O que um reporte de avaria apanhou: a bicicleta e o período de uso que acabou de fechar. */
	public record EndedRide(Bicycle bicycle, UsagePeriod period) {
	}

	private final BicycleRepository bicycles;
	private final UsagePeriodRepository periods;
	private final UserRepository users;
	private final FleetService fleet;

	BicycleMaintenance(BicycleRepository bicycles, UsagePeriodRepository periods, UserRepository users,
			FleetService fleet) {
		this.bicycles = bicycles;
		this.periods = periods;
		this.users = users;
		this.fleet = fleet;
	}

	/** Bloqueia a bicicleta até ao fim da transação de quem chama, que por isso tem de existir. */
	@Transactional(propagation = Propagation.MANDATORY)
	public Optional<Bicycle> lock(String fleetId) {
		return bicycles.findByFleetIdForUpdate(fleetId);
	}

	/**
	 * Termina a viagem aberta do estafeta por causa de uma avaria: fecha o período de uso e a utilização, e a
	 * bicicleta fica {@code SUSPEITA_AVARIA}, onde estiver, sem poder ser reservada (BR-EST08-07). Devolve nada se o
	 * estafeta não tiver uma viagem aberta.
	 *
	 * <p>Bloqueia o estafeta e depois a bicicleta, pela mesma ordem da reserva e do levantamento: dois reportes
	 * simultâneos são tratados um a um e o segundo já não encontra a viagem.
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public Optional<EndedRide> endRideForFault(Long courierId, Instant when) {
		users.findByIdForUpdate(courierId);
		return periods.findOpenBicycleFleetId(courierId).map(fleetId -> {
			Bicycle bicycle = bicycles.findByFleetIdForUpdate(fleetId).orElseThrow();
			UsagePeriod period = periods.findOpenByCourier(courierId).orElseThrow();
			period.end(when);
			period.getUsage().end(when);
			bicycle.setStatus(BicycleStatus.SUSPEITA_AVARIA);
			blockForFault(bicycle);
			return new EndedRide(bicycle, period);
		});
	}

	/**
	 * Impede novas reservas e levantamentos. A bicicleta, que já deve estar bloqueada com {@link #lock}, mantém o
	 * estado e o hub, para o operador saber onde a encontrar.
	 */
	public void blockForFault(Bicycle bicycle) {
		bicycle.setFaultBlocked(true);
	}

	/**
	 * Devolve ao serviço uma bicicleta reparada (BR-MAN-14): retira o impedimento por avaria e, se estiver fora de um
	 * hub, coloca-a {@code DISPONIVEL} no hub indicado (BR-MAN-16). Uma bicicleta {@code SUSPEITA_AVARIA} passa por
	 * {@code MANUTENCAO}: a recolha e a reparação acontecem no mesmo fecho. Noutros estados, a bicicleta não muda.
	 * Quem chama já deve ter a bicicleta bloqueada; o hub é bloqueado aqui (ordem: bicicleta, depois hub).
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public void returnToService(Bicycle bicycle, String hubIdentifier) {
		switch (bicycle.getStatus()) {
			case DISPONIVEL -> bicycle.setFaultBlocked(false);
			case MANUTENCAO, SUSPEITA_AVARIA -> {
				if (hubIdentifier == null || hubIdentifier.isBlank()) {
					throw new FleetException.InvalidRequest("É obrigatório indicar o hub onde a bicicleta fica");
				}
				fleet.placeInHub(bicycle, hubIdentifier);
				bicycle.setFaultBlocked(false);
				if (bicycle.getStatus() == BicycleStatus.SUSPEITA_AVARIA) {
					bicycle.setStatus(BicycleStatus.MANUTENCAO);
				}
				bicycle.setStatus(BicycleStatus.DISPONIVEL);
			}
			default -> {
				// RESERVADA, EM_USO ou RETIRADA: o fecho não mexe na bicicleta
			}
		}
	}
}
