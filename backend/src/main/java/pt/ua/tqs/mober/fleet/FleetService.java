package pt.ua.tqs.mober.fleet;

import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Inventário da frota: registo de hubs e bicicletas e mudanças administrativas de estado (US-ADM-01), e
 * rebalanceamento entre hubs (US-OP-03).
 * As regras violadas são {@link FleetException}; este serviço não conhece HTTP.
 */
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

	@Schema(description = "Hub com a ocupação atual")
	record HubView(
			@Schema(description = "Identificador único do hub") String identifier,
			@Schema(description = "Nome do hub") String name,
			@Schema(description = "Latitude em graus decimais") BigDecimal latitude,
			@Schema(description = "Longitude em graus decimais") BigDecimal longitude,
			@Schema(description = "Número total de vagas") int capacity,
			@Schema(description = "Se o hub aceita bicicletas e reservas") boolean active,
			@Schema(description = "Vagas ocupadas por bicicletas DISPONIVEL ou RESERVADA") long occupied,
			@Schema(description = "Vagas livres (capacidade menos ocupadas)") long freeSlots,
			@Schema(description = "Bicicletas que se podem reservar agora (bateria >= 75 %, sem avaria e hub ativo)") long eligibleBicycles) {
	}

	@Schema(description = "Bicicleta da frota")
	record BicycleView(
			@Schema(description = "Identificador da bicicleta na frota") String fleetId,
			@Schema(description = "Hub onde está; vazio se estiver fora de um hub") String hubIdentifier,
			@Schema(description = "Estado da bicicleta") BicycleStatus status,
			@Schema(description = "Última bateria conhecida, de 0 a 100; vazio se desconhecida") BigDecimal batteryPercent,
			@Schema(description = "Se pode ser reservada ou levantada agora") boolean eligibleForBooking) {
	}

	private final HubRepository hubs;
	private final BicycleRepository bicycles;
	private final FleetProperties properties;
	private final Clock clock;
	private final org.springframework.context.ApplicationEventPublisher events;

	record BatteryChanged(String fleetId) {}

	FleetService(HubRepository hubs, BicycleRepository bicycles, FleetProperties properties, Clock clock,
			org.springframework.context.ApplicationEventPublisher events) {
		this.events = events;
		this.hubs = hubs;
		this.bicycles = bicycles;
		this.properties = properties;
		this.clock = clock;
	}

	@Transactional
	HubView createHub(String identifier, String name, BigDecimal latitude, BigDecimal longitude, int capacity) {
		if (hubs.existsByIdentifier(identifier)) {
			throw new FleetException.Duplicate("Já existe um hub com este identificador");
		}
		if (hubs.existsByNameKey(Hub.nameKey(name))) {
			throw new FleetException.Duplicate("Já existe um hub com este nome");
		}
		Hub hub = new Hub(identifier, name.strip(), latitude, longitude, capacity);
		try {
			hubs.saveAndFlush(hub);
		} catch (DataIntegrityViolationException e) {
			// As restrições unique também protegem contra registos simultâneos
			throw new FleetException.Duplicate("Já existe um hub com este identificador ou nome", e);
		}
		return view(hub);
	}

	@Transactional(readOnly = true)
	List<HubView> listHubs() {
		return hubs.findAll().stream().map(this::view).toList();
	}

	@Transactional
	BicycleView registerBicycle(String fleetId, String hubIdentifier) {
		// O hub fica bloqueado até ao fim da transação: contar a ocupação e inserir é atómico
		Hub hub = lockHub(hubIdentifier);
		if (bicycles.existsByFleetId(fleetId)) {
			throw new FleetException.Duplicate("Já existe uma bicicleta com este identificador");
		}
		requireFreeSlot(hub);
		Bicycle bicycle = new Bicycle(fleetId, hub);
		try {
			bicycles.saveAndFlush(bicycle);
		} catch (DataIntegrityViolationException e) {
			throw new FleetException.Duplicate("Já existe uma bicicleta com este identificador", e);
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

	/**
	 * Desativar ({@code MANUTENCAO}), ativar ({@code DISPONIVEL}, com hub de destino) ou retirar
	 * ({@code RETIRADA}). Ao sair de um hub a bicicleta liberta a vaga na mesma operação.
	 * A bicicleta é bloqueada antes de se validar a transição, por isso pedidos simultâneos são tratados um a um.
	 */
	@Transactional
	BicycleView changeStatus(String fleetId, BicycleStatus target, String hubIdentifier) {
		if (!ADMIN_SOURCES.containsKey(target)) {
			throw new FleetException.InvalidRequest("O administrador só pode pedir MANUTENCAO, DISPONIVEL ou RETIRADA");
		}
		Bicycle bicycle = bicycles.findByFleetIdForUpdate(fleetId)
				.orElseThrow(() -> new FleetException.NotFound("Bicicleta não encontrada"));
		requireNoPendingPickup(bicycle);
		BicycleStatus current = bicycle.getStatus();
		if (!current.canTransitionTo(target)) {
			throw new FleetException.InvalidTransition("Transição não permitida: %s -> %s".formatted(current, target));
		}
		if (!ADMIN_SOURCES.get(target).contains(current)) {
			throw new FleetException.TransitionOfAnotherFlow(
					"A transição %s -> %s existe, mas é feita por %s e não pelo pedido administrativo"
							.formatted(current, target, flowOf(current, target)));
		}
		if (target == BicycleStatus.DISPONIVEL) {
			activate(bicycle, hubIdentifier);
		} else {
			bicycle.setCurrentHub(null);
		}
		bicycle.setStatus(target);
		return view(bicycle);
	}

	/**
	 * Mover uma bicicleta disponível de um hub para outro (BR-INV-11). A bicicleta fica bloqueada e é verificada
	 * antes de o destino ser bloqueado (ordem: bicicleta, depois hub). A origem não é bloqueada: libertar uma vaga
	 * não precisa disso, e assim dois movimentos cruzados nunca ficam um à espera do outro.
	 */
	@Transactional
	BicycleView moveBicycle(String fleetId, String fromHubIdentifier, String toHubIdentifier) {
		if (fromHubIdentifier.equals(toHubIdentifier)) {
			throw new FleetException.InvalidRequest("O hub de destino tem de ser diferente do hub de origem");
		}
		Bicycle bicycle = bicycles.findByFleetIdForUpdate(fleetId)
				.orElseThrow(() -> new FleetException.NotFound("Bicicleta não encontrada"));
		requireNoPendingPickup(bicycle);
		if (bicycle.getStatus() != BicycleStatus.DISPONIVEL) {
			throw new FleetException.NotAvailable(
					"Só se movem bicicletas DISPONIVEL; esta está %s".formatted(bicycle.getStatus()));
		}
		Hub current = bicycle.getCurrentHub();
		if (current == null || !current.getIdentifier().equals(fromHubIdentifier)) {
			throw new FleetException.LocationMismatch("A bicicleta não está no hub de origem indicado");
		}
		if (bicycle.isUseBlocked()) {
			throw new FleetException.FaultBlocked("A bicicleta tem um impedimento por avaria por resolver");
		}
		placeInHub(bicycle, toHubIdentifier);
		return view(bicycle);
	}

	/**
	 * Registar a bateria depois de uma troca no local (BR-INV-12). A bicicleta é bloqueada: o Hibernate grava a
	 * linha inteira, e sem bloqueio uma retirada simultânea podia ser desfeita por esta gravação.
	 */
	@Transactional
	BicycleView recordBattery(String fleetId, int percent) {
		Bicycle bicycle = bicycles.findByFleetIdForUpdate(fleetId)
				.orElseThrow(() -> new FleetException.NotFound("Bicicleta não encontrada"));
		requireNoPendingPickup(bicycle);
		if (bicycle.getStatus() != BicycleStatus.DISPONIVEL) {
			throw new FleetException.NotAvailable(
					"Só se regista a bateria de bicicletas DISPONIVEL; esta está %s".formatted(bicycle.getStatus()));
		}
		bicycle.replaceBattery(percent, clock.instant());
		events.publishEvent(new BatteryChanged(fleetId));
		return view(bicycle);
	}

	private void activate(Bicycle bicycle, String hubIdentifier) {
		if (hubIdentifier == null || hubIdentifier.isBlank()) {
			throw new FleetException.InvalidRequest("É obrigatório indicar o hub de destino");
		}
		if (bicycle.isUseBlocked()) {
			throw new FleetException.FaultBlocked("A bicicleta tem um impedimento por avaria por resolver");
		}
		placeInHub(bicycle, hubIdentifier);
	}

	private void requireNoPendingPickup(Bicycle bicycle) {
		if (bicycle.hasPendingPickup()) {
			throw new FleetException.NotAvailable("A bicicleta tem um levantamento pendente.");
		}
	}

	/**
	 * Único sítio onde uma bicicleta já registada passa a ocupar uma vaga (BR-INV-04): bloqueia o hub, confirma que
	 * está ativo e tem vaga, e associa a bicicleta, tudo na transação de quem chama. A futura devolução no hub
	 * tem de usar este método. Quem chama já deve ter a bicicleta bloqueada (ordem: bicicleta, depois hub).
	 */
	void placeInHub(Bicycle bicycle, String hubIdentifier) {
		Hub hub = lockHub(hubIdentifier);
		requireFreeSlot(hub);
		bicycle.setCurrentHub(hub);
	}

	private Hub lockHub(String identifier) {
		Hub hub = hubs.findByIdentifierForUpdate(identifier)
				.orElseThrow(() -> new FleetException.NotFound("Hub não encontrado"));
		if (!hub.isActive()) {
			throw new FleetException.HubInactive("O hub está inativo");
		}
		return hub;
	}

	private void requireFreeSlot(Hub hub) {
		if (bicycles.countByCurrentHub(hub) >= hub.getCapacity()) {
			throw new FleetException.HubFull("O hub não tem vagas livres");
		}
	}

	private HubView view(Hub hub) {
		long occupied = bicycles.countByCurrentHub(hub);
		// A regra de elegibilidade fica num só sítio (Bicycle.isEligibleForBooking)
		long eligible = bicycles.findByCurrentHubIdentifier(hub.getIdentifier()).stream()
				.filter(bicycle -> bicycle.isEligibleForBooking(properties.minBatteryPercent())).count();
		return new HubView(hub.getIdentifier(), hub.getName(), hub.getLatitude(), hub.getLongitude(),
				hub.getCapacity(), hub.isActive(), occupied, hub.getCapacity() - occupied, eligible);
	}

	private BicycleView view(Bicycle bicycle) {
		Hub hub = bicycle.getCurrentHub();
		return new BicycleView(bicycle.getFleetId(), hub == null ? null : hub.getIdentifier(), bicycle.getStatus(),
				bicycle.getBatteryPercent(), bicycle.isEligibleForBooking(properties.minBatteryPercent()));
	}

	/**
	 * O fluxo que faz uma transição do diagrama que o administrador não pode pedir
	 * (docs/base_de_dados/estados-bicicleta). Por exemplo, {@code SUSPEITA_AVARIA -> MANUTENCAO} é a recolha
	 * pelo operador, que fecha o período de uso aberto e fica registada num ticket.
	 */
	private static String flowOf(BicycleStatus current, BicycleStatus target) {
		return switch (current) {
			case RESERVADA -> "o cancelamento ou a expiração da reserva";
			case EM_USO -> target == BicycleStatus.DISPONIVEL ? "a devolução no hub"
					: "a recolha confirmada pelo operador";
			case SUSPEITA_AVARIA -> "a recolha confirmada pelo operador";
			default -> "outro fluxo";
		};
	}
}
