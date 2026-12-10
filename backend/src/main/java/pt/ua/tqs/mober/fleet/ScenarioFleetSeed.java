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
import org.springframework.transaction.annotation.Transactional;

import tools.jackson.databind.JsonNode;
import tools.jackson.dataformat.yaml.YAMLMapper;

/**
 * Cria os hubs e as bicicletas do cenário do simulador ({@code mober.seed.scenario}, o mesmo {@code mober.yml}), para a
 * telemetria encontrar as bicicletas que publica. Só cria o que falta: arrancar de novo não duplica nada nem desfaz
 * o que o administrador mudou entretanto.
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
	private final HubRepository hubs;
	private final BicycleRepository bicycles;

	ScenarioFleetSeed(@Value("${mober.seed.scenario}") Resource scenario, HubRepository hubs,
			BicycleRepository bicycles) {
		this.scenario = scenario;
		this.hubs = hubs;
		this.bicycles = bicycles;
	}

	@Override
	@Transactional
	public void run(ApplicationArguments args) throws IOException {
		JsonNode root;
		try (InputStream in = scenario.getInputStream()) {
			root = new YAMLMapper().readTree(in);
		}
		int newHubs = 0;
		int newBicycles = 0;
		for (JsonNode hub : root.path("hubs")) {
			String identifier = hub.path("id").asString();
			String name = hub.path("name").asString();
			if (!hubs.existsByIdentifier(identifier) && !hubs.existsByNameKey(Hub.nameKey(name))) {
				hubs.save(new Hub(identifier, name, new BigDecimal(hub.path("position").path("lat").asString()),
						new BigDecimal(hub.path("position").path("lon").asString()), HUB_CAPACITY));
				newHubs++;
			}
		}
		for (JsonNode vehicle : root.path("vehicles")) {
			String fleetId = vehicle.path("id").asString();
			Hub hub = hubs.findByIdentifier(vehicle.path("hub").asString()).orElse(null);
			if (hub != null && !bicycles.existsByFleetId(fleetId)) {
				bicycles.save(new Bicycle(fleetId, hub));
				newBicycles++;
			}
		}
		LOG.info("Cenário {}: {} hubs e {} bicicletas criados", scenario.getFilename(), newHubs, newBicycles);
	}
}
