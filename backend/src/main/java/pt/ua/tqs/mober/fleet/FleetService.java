package pt.ua.tqs.mober.fleet;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** Inventário da frota (US-ADM-01): registo de hubs e bicicletas e mudanças administrativas de estado. */
@Service
class FleetService {

	/**
	 * Estados que o administrador pode pedir, com as origens em que o pode fazer. O diagrama também permite,
	 * por exemplo, {@code EM_USO -> MANUTENCAO}, mas isso exige a recolha confirmada pelo operador (Épico 7).
	 */
	static final Map<BicycleStatus, Set<BicycleStatus>> ADMIN_SOURCES = Map.of(
			BicycleStatus.MANUTENCAO, Set.of(BicycleStatus.DISPONIVEL),
			BicycleStatus.DISPONIVEL, Set.of(BicycleStatus.MANUTENCAO),
			BicycleStatus.RETIRADA, Set.of(BicycleStatus.DISPONIVEL, BicycleStatus.MANUTENCAO));

	record HubView(String identifier, String name, BigDecimal latitude, BigDecimal longitude, int capacity,
			boolean active, long occupied, long freeSlots) {
	}

	record BicycleView(String fleetId, String hubIdentifier, BicycleStatus status, BigDecimal batteryPercent,
			boolean eligibleForBooking) {
	}

	private final HubRepository hubs;
	private final BicycleRepository bicycles;
	private final FleetProperties properties;

	FleetService(HubRepository hubs, BicycleRepository bicycles, FleetProperties properties) {
		this.hubs = hubs;
		this.bicycles = bicycles;
		this.properties = properties;
	}

	@Transactional
	HubView createHub(String identifier, String name, BigDecimal latitude, BigDecimal longitude, int capacity) {
		if (hubs.existsByIdentifier(identifier)) {
			throw conflict("Já existe um hub com este identificador");
		}
		if (hubs.existsByNameKey(Hub.nameKey(name))) {
			throw conflict("Já existe um hub com este nome");
		}
		Hub hub = new Hub(identifier, name.strip(), latitude, longitude, capacity);
		try {
			hubs.saveAndFlush(hub);
		} catch (DataIntegrityViolationException e) {
			// As restrições unique também protegem contra registos simultâneos
			throw new ResponseStatusException(HttpStatus.CONFLICT, "Já existe um hub com este identificador ou nome", e);
		}
		return view(hub);
	}

	@Transactional(readOnly = true)
	List<HubView> listHubs() {
		return hubs.findAll().stream().map(this::view).toList();
	}

	@Transactional(readOnly = true)
	HubView getHub(String identifier) {
		return view(hubs.findByIdentifier(identifier).orElseThrow(() -> notFound("Hub não encontrado")));
	}

	@Transactional
	BicycleView registerBicycle(String fleetId, String hubIdentifier) {
		// O hub fica bloqueado até ao fim da transação: contar a ocupação e inserir é atómico
		Hub hub = lockHub(hubIdentifier);
		if (bicycles.existsByFleetId(fleetId)) {
			throw conflict("Já existe uma bicicleta com este identificador");
		}
		requireFreeSlot(hub);
		Bicycle bicycle = new Bicycle(fleetId, hub);
		try {
			bicycles.saveAndFlush(bicycle);
		} catch (DataIntegrityViolationException e) {
			throw new ResponseStatusException(HttpStatus.CONFLICT, "Já existe uma bicicleta com este identificador", e);
		}
		return view(bicycle);
	}

	@Transactional(readOnly = true)
	List<BicycleView> listBicycles(BicycleStatus status, String hubIdentifier) {
		List<Bicycle> found;
		if (status != null && hubIdentifier != null) {
			found = bicycles.findByStatusAndCurrentHubIdentifier(status, hubIdentifier);
		} else if (status != null) {
			found = bicycles.findByStatus(status);
		} else if (hubIdentifier != null) {
			found = bicycles.findByCurrentHubIdentifier(hubIdentifier);
		} else {
			found = bicycles.findAll();
		}
		return found.stream().map(this::view).toList();
	}

	@Transactional(readOnly = true)
	BicycleView getBicycle(String fleetId) {
		return view(find(fleetId));
	}

	/**
	 * Desativar ({@code MANUTENCAO}), ativar ({@code DISPONIVEL}, com hub de destino) ou retirar
	 * ({@code RETIRADA}). Ao sair de um hub a bicicleta liberta a vaga na mesma operação.
	 */
	@Transactional
	BicycleView changeStatus(String fleetId, BicycleStatus target, String hubIdentifier) {
		if (!ADMIN_SOURCES.containsKey(target)) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
					"O administrador só pode pedir MANUTENCAO, DISPONIVEL ou RETIRADA");
		}
		Bicycle bicycle = find(fleetId);
		BicycleStatus current = bicycle.getStatus();
		if (!current.canTransitionTo(target) || !ADMIN_SOURCES.get(target).contains(current)) {
			throw conflict("Transição não permitida: %s -> %s".formatted(current, target));
		}
		if (target == BicycleStatus.DISPONIVEL) {
			activate(bicycle, hubIdentifier);
		} else {
			bicycle.setCurrentHub(null);
		}
		bicycle.setStatus(target);
		return view(bicycle);
	}

	private void activate(Bicycle bicycle, String hubIdentifier) {
		if (hubIdentifier == null || hubIdentifier.isBlank()) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "É obrigatório indicar o hub de destino");
		}
		if (bicycle.isFaultBlocked()) {
			throw conflict("A bicicleta tem um impedimento por avaria por resolver");
		}
		Hub hub = lockHub(hubIdentifier);
		requireFreeSlot(hub);
		bicycle.setCurrentHub(hub);
	}

	private Hub lockHub(String identifier) {
		Hub hub = hubs.findByIdentifierForUpdate(identifier).orElseThrow(() -> notFound("Hub não encontrado"));
		if (!hub.isActive()) {
			throw conflict("O hub está inativo");
		}
		return hub;
	}

	private void requireFreeSlot(Hub hub) {
		if (bicycles.countByCurrentHub(hub) >= hub.getCapacity()) {
			throw conflict("O hub não tem vagas livres");
		}
	}

	private Bicycle find(String fleetId) {
		return bicycles.findByFleetId(fleetId).orElseThrow(() -> notFound("Bicicleta não encontrada"));
	}

	private HubView view(Hub hub) {
		long occupied = bicycles.countByCurrentHub(hub);
		return new HubView(hub.getIdentifier(), hub.getName(), hub.getLatitude(), hub.getLongitude(),
				hub.getCapacity(), hub.isActive(), occupied, hub.getCapacity() - occupied);
	}

	private BicycleView view(Bicycle bicycle) {
		Hub hub = bicycle.getCurrentHub();
		return new BicycleView(bicycle.getFleetId(), hub == null ? null : hub.getIdentifier(), bicycle.getStatus(),
				bicycle.getBatteryPercent(), bicycle.isEligibleForBooking(properties.minBatteryPercent()));
	}

	private static ResponseStatusException conflict(String reason) {
		return new ResponseStatusException(HttpStatus.CONFLICT, reason);
	}

	private static ResponseStatusException notFound(String reason) {
		return new ResponseStatusException(HttpStatus.NOT_FOUND, reason);
	}
}
