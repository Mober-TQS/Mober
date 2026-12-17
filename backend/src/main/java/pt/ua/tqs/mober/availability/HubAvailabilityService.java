package pt.ua.tqs.mober.availability;

import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;

/** Calcula disponibilidade a partir dos dados de postos e bicicletas. */
public final class HubAvailabilityService {
	public record Hub(String identifier, String name, BigDecimal latitude, BigDecimal longitude, boolean active, int capacity) { }
	public record Bike(String fleetId, String hubIdentifier, boolean eligible, BigDecimal battery) { }
	public record Snapshot(List<Hub> hubs, List<Bike> bikes) {
		public Snapshot {
			hubs = List.copyOf(hubs);
			bikes = List.copyOf(bikes);
		}
	}
	@Schema(description = "Bicicleta que se pode reservar")
	public record AvailableBike(
			@Schema(description = "Identificador da bicicleta") String fleetId,
			@Schema(description = "Bateria de 0 a 100") BigDecimal battery) { }
	public record AvailableHub(String identifier, String name, BigDecimal latitude, BigDecimal longitude,
			List<AvailableBike> bikes, long freeSlots) {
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

	public HubAvailabilityService(Source source) {
		this.source = Objects.requireNonNull(source);
	}

	public List<AvailableHub> findAvailability() {
		Snapshot snapshot = source.snapshot();
		return snapshot.hubs().stream().filter(Hub::active).map(hub -> {
			List<AvailableBike> available = snapshot.bikes().stream()
					.filter(bike -> Objects.equals(bike.hubIdentifier(), hub.identifier()))
					.filter(Bike::eligible)
					.map(bike -> new AvailableBike(bike.fleetId(), bike.battery())).toList();
			long occupied = snapshot.bikes().stream()
					.filter(bike -> Objects.equals(bike.hubIdentifier(), hub.identifier())).count();
			return new AvailableHub(hub.identifier(), hub.name(), hub.latitude(), hub.longitude(), available,
					Math.max(0, hub.capacity() - occupied));
		}).toList();
	}
}
