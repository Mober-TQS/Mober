package pt.ua.tqs.mober.fleet;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Component;

import tools.jackson.databind.JsonNode;
import tools.jackson.dataformat.yaml.YAMLMapper;

/**
 * Cria os hubs e as bicicletas do cenário do simulador ({@code mober.seed.scenario}, o mesmo {@code mober.yml}), para a
 * telemetria encontrar as bicicletas que publica. Só cria o que falta: arrancar de novo não duplica nada nem desfaz
 * o que o administrador mudou entretanto. Cria através do {@link FleetService}, com as mesmas regras da API (hub
 * ativo e com vaga); o que for recusado fica registado no log.
 *
 * <p>A bateria não é copiada do cenário: fica vazia até chegar a primeira leitura (cerca de 10 s), como numa
 * bicicleta nova. Sem a propriedade (testes, backend sozinho) nada é criado.
 */
@Component
@ConditionalOnProperty(prefix = "mober.seed", name = "scenario")
class ScenarioFleetSeed implements ApplicationRunner {

	/** O cenário não diz a capacidade dos hubs; 8 deixa vagas livres para devoluções e rebalanceamento. */
	static final int HUB_CAPACITY = 8;

	private static final Logger LOG = LoggerFactory.getLogger(ScenarioFleetSeed.class);

	private final Resource scenario;
	private final FleetService fleet;
	private final HubRepository hubs;
	private final BicycleRepository bicycles;

	ScenarioFleetSeed(@Value("${mober.seed.scenario}") Resource scenario, FleetService fleet, HubRepository hubs,
			BicycleRepository bicycles) {
		this.scenario = scenario;
		this.fleet = fleet;
		this.hubs = hubs;
		this.bicycles = bicycles;
	}

	/**
	 * Sem {@code @Transactional}: cada hub e cada bicicleta é criado na sua própria transação. Com uma só, a primeira
	 * recusa desfazia tudo o resto e impedia a aplicação de arrancar.
	 */
	@Override
	public void run(ApplicationArguments args) throws IOException {
		JsonNode root;
		try (InputStream in = scenario.getInputStream()) {
			root = new YAMLMapper().readTree(in);
		}
		int newHubs = 0;
		for (JsonNode hub : root.path("hubs")) {
			if (createIfMissing(hub)) {
				newHubs++;
			}
		}
		int newBicycles = 0;
		for (JsonNode vehicle : root.path("vehicles")) {
			if (registerIfMissing(vehicle.path("id").asString(), vehicle.path("hub").asString())) {
				newBicycles++;
			}
		}
		LOG.info("Cenário {}: {} hubs e {} bicicletas criados", scenario.getFilename(), newHubs, newBicycles);
	}

	private boolean createIfMissing(JsonNode hub) {
		String identifier = hub.path("id").asString();
		if (hubs.existsByIdentifier(identifier)) {
			return false;
		}
		try {
			fleet.createHub(identifier, hub.path("name").asString(),
					new BigDecimal(hub.path("position").path("lat").asString()),
					new BigDecimal(hub.path("position").path("lon").asString()), HUB_CAPACITY);
			return true;
		} catch (FleetException e) {
			LOG.warn("Hub {} do cenário não criado: {}", identifier, e.getMessage());
			return false;
		}
	}

	private boolean registerIfMissing(String fleetId, String hubIdentifier) {
		if (bicycles.existsByFleetId(fleetId)) {
			return false;
		}
		try {
			fleet.registerBicycle(fleetId, hubIdentifier);
			return true;
		} catch (FleetException e) {
			LOG.warn("Bicicleta {} do cenário não criada (hub {}): {}", fleetId, hubIdentifier, e.getMessage());
			return false;
		}
	}
}
