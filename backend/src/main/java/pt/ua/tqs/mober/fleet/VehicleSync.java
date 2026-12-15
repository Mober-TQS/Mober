package pt.ua.tqs.mober.fleet;

import java.util.List;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;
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

	private enum Kind { READING, FAULT, RETURN, BATTERY }

	/** A presença da chave reserva um único envio por bicicleta, inclusive durante a espera pelo MQTT. */
	private final Map<String, LinkedHashMap<Kind, Runnable>> pending = new HashMap<>();

	@Autowired
	VehicleSync(BicycleRepository bicycles, MqttUnlockAdapter mqtt, TransactionOperations transactions,
			@Value("${mober.vehicle-sync.workers:4}") int workers) {
		this(bicycles, mqtt, transactions, Executors.newFixedThreadPool(workers,
				Thread.ofPlatform().daemon().name("vehicle-sync-", 1).factory()));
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

	/** A última leitura aceite substitui a anterior sem perder as ordens de manutenção. */
	public void reconcile(TelemetryReading reading) {
		enqueue(reading.fleetId(), Kind.READING, () -> sendMissing(reading));
	}

	@TransactionalEventListener
	void faultChanged(BicycleMaintenance.FaultChanged event) {
		schedule(event.fleetId(), Kind.FAULT);
	}

	@TransactionalEventListener
	void returned(RideReturnService.Returned event) {
		schedule(event.fleetId(), Kind.RETURN);
	}

	@TransactionalEventListener
	void batteryChanged(FleetService.BatteryChanged event) {
		schedule(event.fleetId(), Kind.BATTERY);
	}

	private void schedule(String fleetId, Kind kind) {
		enqueue(fleetId, kind, () -> {
			VehicleOrder order = transactions.execute(status -> bicycles.findByFleetId(fleetId)
					.filter(bike -> !bike.hasPendingPickup() && bike.getStatus() != BicycleStatus.RETIRADA)
					.map(bike -> currentOrder(bike, kind)).orElse(null));
			if (order != null) send(fleetId, order);
		});
	}

	private static VehicleOrder currentOrder(Bicycle bike, Kind kind) {
		return switch (kind) {
			case BATTERY -> VehicleOrder.setBattery(bike);
			case RETURN -> bike.parkingPending() && bike.getCurrentHub() != null
					? VehicleOrder.parkAt(bike.getCurrentHub(), bike.movementVersion()) : null;
			case FAULT -> {
				if (bike.isFaultBlocked()) yield VehicleOrder.CHARGE_OFF;
				yield bike.repairPending() && bike.reportedFaultId() != null
						? VehicleOrder.clearFault(bike.reportedFaultId()) : null;
			}
			case READING -> throw new IllegalArgumentException("A reconciliação requer uma leitura");
		};
	}

	private void enqueue(String fleetId, Kind kind, Runnable task) {
		boolean start;
		synchronized (pending) {
			start = !pending.containsKey(fleetId);
			var queue = pending.computeIfAbsent(fleetId, ignored -> new LinkedHashMap<>());
			queue.putLast(kind, task);
		}
		if (start) dispatch(fleetId);
	}

	private void dispatch(String fleetId) {
		try {
			sender.execute(() -> runNext(fleetId));
		} catch (java.util.concurrent.RejectedExecutionException e) {
			synchronized (pending) {
				pending.remove(fleetId);
			}
			LOG.warn("Envio recusado para {}", fleetId, e);
		}
	}

	/** Não mantém o monitor durante o acesso à BD ou ao broker. Uma tarefa por turno evita monopolizar o executor. */
	private void runNext(String fleetId) {
		Runnable task;
		synchronized (pending) {
			task = pending.get(fleetId).pollFirstEntry().getValue();
		}
		try {
			task.run();
		} catch (RuntimeException e) {
			LOG.error("Não foi possível alinhar a bicicleta {}", fleetId, e);
		} finally {
			boolean more;
			synchronized (pending) {
				more = !pending.get(fleetId).isEmpty();
				if (!more) pending.remove(fleetId);
			}
			if (more) dispatch(fleetId);
		}
	}

	private void sendMissing(TelemetryReading reading) {
		List<VehicleOrder> orders = transactions.execute(status -> bicycles.findByFleetId(reading.fleetId())
				.map(bicycle -> VehicleOrder.missing(bicycle, reading))
				.orElse(List.of()));
		for (VehicleOrder order : orders) {
			if (!send(reading.fleetId(), order)) return;
		}
	}

	private boolean send(String fleetId, VehicleOrder order) {
		MqttUnlockAdapter.Result result = mqtt.send(fleetId, order);
		if (result == null || result.status() != MqttUnlockAdapter.Status.COMPLETED) {
			LOG.warn("Ordem {} à bicicleta {} não confirmada, será repetida na próxima leitura", order.command(), fleetId);
			return false;
		}
		if ("park".equals(order.command())) {
			long version = (long) order.data().get("movementVersion");
			String hubId = (String) order.data().get("hubId");
			transactions.executeWithoutResult(status -> bicycles.findByFleetIdForUpdate(fleetId)
					.ifPresent(bike -> bike.confirmParking(version, hubId)));
		}
		if ("clear_fault".equals(order.command())) {
			var id = java.util.UUID.fromString((String) order.data().get("faultId"));
			transactions.executeWithoutResult(status -> bicycles.findByFleetIdForUpdate(fleetId)
					.ifPresent(bike -> bike.confirmRepair(id)));
		}
		return true;
	}
}
