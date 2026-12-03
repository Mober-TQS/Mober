package pt.ua.tqs.mober.fleet;

import java.util.List;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import pt.ua.tqs.mober.availability.HubAvailabilityService;

/** Adapta a persistência ao contrato independente do cálculo de disponibilidade. */
@Component
public class PersistentAvailabilitySource implements HubAvailabilityService.Source {

	private final HubRepository hubs;
	private final BikeRepository bikes;

	public PersistentAvailabilitySource(HubRepository hubs, BikeRepository bikes) {
		this.hubs = hubs;
		this.bikes = bikes;
	}

	@Override
	@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, propagation = Propagation.REQUIRES_NEW)
	public HubAvailabilityService.Snapshot snapshot() {
		List<HubAvailabilityService.Bike> currentBikes = findBikes();
		return new HubAvailabilityService.Snapshot(findHubs(), currentBikes);
	}

	@Override
	@Transactional(readOnly = true)
	public List<HubAvailabilityService.Hub> findHubs() {
		return hubs.findAll().stream()
				.map(hub -> new HubAvailabilityService.Hub(hub.getId(), hub.getNome(), hub.getLatitude(),
						hub.getLongitude(), hub.isAtivo()))
				.toList();
	}

	@Override
	@Transactional(readOnly = true)
	public List<HubAvailabilityService.Bike> findBikes() {
		return bikes.findAll().stream()
				.map(bike -> new HubAvailabilityService.Bike(bike.getId(),
						bike.getHubAtual() == null ? null : bike.getHubAtual().getId(),
						bike.getEstadoOperacional().name(), bike.isImpedidaAvaria(), bike.getNivelBateria()))
				.toList();
	}
}
