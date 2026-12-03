package pt.ua.tqs.mober.availability;

import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;

/** Calcula disponibilidade a partir dos dados de postos e bicicletas. */
public final class HubAvailabilityService {
	public record Hub(long id, String name, BigDecimal latitude, BigDecimal longitude, boolean active) { }
	public record Bike(long id, Long hubId, String operationalState, boolean faultBlocked, BigDecimal battery) { }
	public record Snapshot(List<Hub> hubs, List<Bike> bikes) {
		public Snapshot {
			hubs = List.copyOf(hubs);
			bikes = List.copyOf(bikes);
		}
	}
	public record AvailableBike(long id, BigDecimal battery) { }
	public record AvailableHub(long id, String name, BigDecimal latitude, BigDecimal longitude,
			List<AvailableBike> bikes) {
		public AvailableHub {
			bikes = List.copyOf(bikes);
		}
		public int availableCount() {
			return bikes.size();
		}
	}

	/** O fornecedor deve devolver os postos pretendidos e as bicicletas atualmente associadas. */
	public interface Source {
		List<Hub> findHubs();
		List<Bike> findBikes();

		default Snapshot snapshot() {
			List<Bike> bikes = findBikes();
			return new Snapshot(findHubs(), bikes);
		}
	}

	private final Source source;
	private final BigDecimal minimumBattery;

	public HubAvailabilityService(Source source, BigDecimal minimumBattery) {
		this.source = Objects.requireNonNull(source);
		this.minimumBattery = Objects.requireNonNull(minimumBattery);
		// Validar a configuração mesmo quando não existem bicicletas.
		BikeEligibility.isEligible(false, false, false, null, minimumBattery);
	}

	public List<AvailableHub> findAvailability() {
		Snapshot snapshot = source.snapshot();
		return snapshot.hubs().stream().filter(Hub::active).map(hub -> {
			List<AvailableBike> available = snapshot.bikes().stream()
					.filter(bike -> Objects.equals(bike.hubId(), hub.id()))
					.filter(bike -> BikeEligibility.isEligible("DISPONIVEL".equals(bike.operationalState()),
							hub.active(), bike.faultBlocked(), bike.battery(), minimumBattery))
					.map(bike -> new AvailableBike(bike.id(), bike.battery())).toList();
			return new AvailableHub(hub.id(), hub.name(), hub.latitude(), hub.longitude(), available);
		}).toList();
	}
}
