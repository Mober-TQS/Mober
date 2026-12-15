package pt.ua.tqs.mober.fleet;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Uma ordem da plataforma à bicicleta: o nome do comando no contrato do simulador e os dados que ele leva.
 *
 * <p>As ordens não nascem nos serviços que mudam o estado. A cada leitura, {@link #missing} compara o que a bicicleta
 * reporta com o que está na base de dados e devolve o que falta: uma mensagem perdida ou um reinício do simulador
 * corrigem-se na leitura seguinte.
 */
record VehicleOrder(String command, Map<String, Object> data) {

	static final VehicleOrder LOCK = new VehicleOrder("lock", Map.of());
	static final VehicleOrder CHARGE_ON = new VehicleOrder("charge_on", Map.of());
	static final VehicleOrder CHARGE_OFF = new VehicleOrder("charge_off", Map.of());
	static final VehicleOrder CLEAR_FAULT = new VehicleOrder("clear_fault", Map.of());

	/** Leva a posição porque o simulador não conhece os hubs criados pelo administrador. */
	static VehicleOrder parkAt(Hub hub) {
		return new VehicleOrder("park", Map.of("hubId", hub.getIdentifier(),
				"position", Map.of("lat", hub.getLatitude(), "lon", hub.getLongitude())));
	}

	/** Numa viagem em curso só se confirma uma reparação; com um levantamento pendente não se envia nada. */
	static List<VehicleOrder> missing(Bicycle bicycle, TelemetryReading reading) {
		if (bicycle.hasPendingPickup()) {
			return List.of();
		}
		return switch (bicycle.getStatus()) {
			case EM_USO -> missingRepair(bicycle, reading);
			case DISPONIVEL, RESERVADA -> missingInService(bicycle, reading);
			case SUSPEITA_AVARIA, MANUTENCAO, RETIRADA -> missingOutOfService(reading);
		};
	}

	private static List<VehicleOrder> missingInService(Bicycle bicycle, TelemetryReading reading) {
		List<VehicleOrder> orders = new ArrayList<>();
		Hub hub = bicycle.getCurrentHub();
		if (hub != null && (reading.lockState() == Bicycle.LockState.UNLOCKED
				|| !hub.getIdentifier().equals(reading.hubId()))) {
			orders.add(parkAt(hub));
		}
		boolean shouldCharge = !bicycle.isFaultBlocked();
		if (reading.chargingEnabled() != null && reading.chargingEnabled() != shouldCharge) {
			orders.add(shouldCharge ? CHARGE_ON : CHARGE_OFF);
		}
		orders.addAll(missingRepair(bicycle, reading));
		return orders;
	}

	/** A avaria já foi tratada e o operador já fechou o ticket, mas a bicicleta ainda a comunica. */
	private static List<VehicleOrder> missingRepair(Bicycle bicycle, TelemetryReading reading) {
		return reading.faultCode() != null && reading.faultCode().equals(bicycle.getReportedFault())
				&& !bicycle.isFaultBlocked() ? List.of(CLEAR_FAULT) : List.of();
	}

	/** Pára onde estiver: só o operador a tira de lá. */
	private static List<VehicleOrder> missingOutOfService(TelemetryReading reading) {
		List<VehicleOrder> orders = new ArrayList<>();
		if (reading.lockState() == Bicycle.LockState.UNLOCKED) {
			orders.add(LOCK);
		}
		if (Boolean.TRUE.equals(reading.chargingEnabled())) {
			orders.add(CHARGE_OFF);
		}
		return orders;
	}
}
