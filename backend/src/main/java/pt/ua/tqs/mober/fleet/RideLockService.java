package pt.ua.tqs.mober.fleet;

import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionOperations;

import pt.ua.tqs.mober.user.UserRepository;

/** Bloqueio e desbloqueio temporário do veículo durante paragens curtas (US-EST-04). */
@Service
class RideLockService {

	private static final BigDecimal CRITICAL_BATTERY_PERCENT = new BigDecimal("5.00");

	@Schema(description = "Estado do cadeado da bicicleta em viagem")
	record RideLockView(
			@Schema(description = "Bicicleta em viagem") String bicycleFleetId,
			@Schema(description = "Estado da bicicleta") String bicycleStatus,
			@Schema(description = "Cadeado: LOCKED, UNLOCKED ou UNKNOWN") String lockState) { }

	/** Resultado da primeira fase: já no estado pedido ({@code done}) ou comando a enviar para {@code fleetId}. */
	private record Prepared(String fleetId, RideLockView done) {
		static Prepared done(RideLockView view) {
			return new Prepared(null, view);
		}

		static Prepared send(String fleetId) {
			return new Prepared(fleetId, null);
		}
	}

	private final UserRepository users;
	private final UsageRepository rides;
	private final UsagePeriodRepository periods;
	private final BicycleRepository bicycles;
	private final MqttUnlockAdapter mqtt;
	private final TransactionOperations transactions;

	RideLockService(UserRepository users, UsageRepository rides, UsagePeriodRepository periods,
			BicycleRepository bicycles, MqttUnlockAdapter mqtt, TransactionOperations transactions) {
		this.users = users;
		this.rides = rides;
		this.periods = periods;
		this.bicycles = bicycles;
		this.mqtt = mqtt;
		this.transactions = transactions;
	}

	/** O comando MQTT é enviado fora de transação para não reter bloqueios da BD enquanto se espera pela resposta. */
	@Transactional(propagation = Propagation.NEVER)
	RideLockView lock(Long userId) {
		Prepared prepared = transactions.execute(status -> {
			Bicycle bicycle = lockActiveRideBicycle(userId);
			return bicycle.getLockState() == Bicycle.LockState.LOCKED
					? Prepared.done(viewOf(bicycle)) : Prepared.send(bicycle.getFleetId());
		});
		if (prepared.done() != null) {
			return prepared.done();
		}
		MqttUnlockAdapter.Result result = mqtt.lock(prepared.fleetId(), UUID.randomUUID());
		if (result == null || result.status() != MqttUnlockAdapter.Status.COMPLETED) {
			throw new RideConflict("LOCK_FAILED", "Não foi possível bloquear temporariamente a bicicleta.");
		}
		return record(userId, prepared.fleetId(), Bicycle.LockState.LOCKED);
	}

	/** O comando MQTT é enviado fora de transação para não reter bloqueios da BD enquanto se espera pela resposta. */
	@Transactional(propagation = Propagation.NEVER)
	RideLockView unlock(Long userId) {
		Prepared prepared = transactions.execute(status -> {
			Bicycle bicycle = lockActiveRideBicycle(userId);
			if (bicycle.getLockState() == Bicycle.LockState.UNLOCKED) {
				return Prepared.done(viewOf(bicycle));
			}
			if (bicycle.getBatteryPercent() != null
					&& bicycle.getBatteryPercent().compareTo(CRITICAL_BATTERY_PERCENT) <= 0) {
				throw new RideConflict("CRITICAL_BATTERY",
						"Bateria crítica (5% ou menos): o desbloqueio foi impedido por segurança.");
			}
			return Prepared.send(bicycle.getFleetId());
		});
		if (prepared.done() != null) {
			return prepared.done();
		}
		MqttUnlockAdapter.Result result = mqtt.unlock(prepared.fleetId(), UUID.randomUUID());
		if (result != null && result.status() == MqttUnlockAdapter.Status.REJECTED
				&& "VEHICLE_FAULT".equals(result.reason())) {
			throw new RideConflict("VEHICLE_FAULT",
					"Não foi possível desbloquear a bicicleta devido a uma avaria. Reporta a avaria.");
		}
		if (result == null || result.status() != MqttUnlockAdapter.Status.COMPLETED) {
			throw new RideConflict("UNLOCK_FAILED", "Não foi possível desbloquear a bicicleta.");
		}
		return record(userId, prepared.fleetId(), Bicycle.LockState.UNLOCKED);
	}

	/** Revalida a viagem ativa depois da resposta MQTT antes de guardar o novo estado do cadeado. */
	private RideLockView record(Long userId, String fleetId, Bicycle.LockState lockState) {
		return transactions.execute(status -> {
			Bicycle bicycle = lockActiveRideBicycle(userId);
			if (!bicycle.getFleetId().equals(fleetId)) {
				throw new RideConflict("INVALID_BICYCLE_STATE", "A bicicleta da viagem ativa mudou durante a operação.");
			}
			bicycle.setLockState(lockState);
			return viewOf(bicycle);
		});
	}

	private Bicycle lockActiveRideBicycle(Long userId) {
		users.findByIdForUpdate(userId)
				.orElseThrow(() -> new RideNotFound("USER_NOT_FOUND", "Utilizador inexistente."));
		Usage ride = rides.findByActiveUserId(userId)
				.orElseThrow(() -> new RideNotFound("ACTIVE_RIDE_NOT_FOUND", "Não tens nenhuma viagem ativa."));
		UsagePeriod period = periods.findByActiveUsageId(ride.getId())
				.orElseThrow(() -> new RideNotFound("ACTIVE_RIDE_NOT_FOUND",
						"Não tens nenhuma bicicleta associada à viagem ativa."));
		Bicycle bicycle = bicycles.findByFleetIdForUpdate(period.getBicycle().getFleetId())
				.orElseThrow(() -> new RideNotFound("BICYCLE_NOT_FOUND", "Bicicleta não encontrada."));
		if (bicycle.getStatus() != BicycleStatus.EM_USO) {
			throw new RideConflict("INVALID_BICYCLE_STATE", "A bicicleta não está em utilização.");
		}
		return bicycle;
	}

	private static RideLockView viewOf(Bicycle bicycle) {
		return new RideLockView(bicycle.getFleetId(), bicycle.getStatus().name(), bicycle.getLockState().name());
	}
}
