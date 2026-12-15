package pt.ua.tqs.mober.fleet;

import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionOperations;

import jakarta.annotation.PreDestroy;

/**
 * Mantém as bicicletas alinhadas com a base de dados: a cada leitura envia as ordens que faltam ({@link VehicleOrder}).
 *
 * <p>Esperar pela resposta a um comando pode levar segundos. Por isso os envios correm numa thread própria e fora de
 * transações: um simulador em baixo não atrasa a telemetria, as devoluções nem os pagamentos.
 */
@Component
public class VehicleSync {

	private static final Logger LOG = LoggerFactory.getLogger(VehicleSync.class);

	private final BicycleRepository bicycles;
	private final MqttUnlockAdapter mqtt;
	private final TransactionOperations transactions;
	private final Executor sender;

	/** Bicicletas à espera de vez: com uma chega, porque o estado só é lido na altura do envio. */
	private final Set<String> waiting = ConcurrentHashMap.newKeySet();

	@Autowired
	VehicleSync(BicycleRepository bicycles, MqttUnlockAdapter mqtt, TransactionOperations transactions) {
		this(bicycles, mqtt, transactions,
				Executors.newSingleThreadExecutor(Thread.ofPlatform().daemon().name("vehicle-sync").factory()));
	}

	VehicleSync(BicycleRepository bicycles, MqttUnlockAdapter mqtt, TransactionOperations transactions,
			Executor sender) {
		this.bicycles = bicycles;
		this.mqtt = mqtt;
		this.transactions = transactions;
		this.sender = sender;
	}

	@PreDestroy
	void stop() {
		if (sender instanceof ExecutorService service) {
			service.shutdownNow();
		}
	}

	/** Não espera pelo envio. A leitura deve ser a mais recente da bicicleta. */
	public void reconcile(TelemetryReading reading) {
		if (waiting.add(reading.fleetId())) {
			sender.execute(() -> {
				try {
					sendMissing(reading);
				} catch (RuntimeException e) {
					LOG.error("Não foi possível alinhar a bicicleta {}", reading.fleetId(), e);
				} finally {
					waiting.remove(reading.fleetId());
				}
			});
		}
	}

	private void sendMissing(TelemetryReading reading) {
		List<VehicleOrder> orders = transactions.execute(status -> bicycles.findByFleetId(reading.fleetId())
				.map(bicycle -> VehicleOrder.missing(bicycle, reading))
				.orElse(List.of()));
		for (VehicleOrder order : orders) {
			MqttUnlockAdapter.Result result = mqtt.send(reading.fleetId(), order);
			if (result == null || result.status() != MqttUnlockAdapter.Status.COMPLETED) {
				LOG.warn("Ordem {} à bicicleta {} não confirmada ({}); repete-se na próxima leitura", order.command(),
						reading.fleetId(), result == null ? "sem resposta" : result.reason());
				return;
			}
			LOG.info("Ordem {} cumprida pela bicicleta {}", order.command(), reading.fleetId());
		}
	}
}
