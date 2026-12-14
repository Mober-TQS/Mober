package pt.ua.tqs.mober.fleet;

import java.math.BigDecimal;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import pt.ua.tqs.mober.user.UserRepository;

/** Bloqueio e desbloqueio temporário do veículo durante paragens curtas (US-EST-04). */
@Service
class RideLockService {

	private static final BigDecimal CRITICAL_BATTERY_PERCENT = new BigDecimal("5.00");

	record RideLockView(String bicycleFleetId, String bicycleStatus, String lockState) { }

	private final UserRepository users;
	private final UsageRepository rides;
	private final UsagePeriodRepository periods;
	private final BicycleRepository bicycles;
	private final MqttUnlockAdapter mqtt;

	RideLockService(UserRepository users, UsageRepository rides, UsagePeriodRepository periods,
			BicycleRepository bicycles, MqttUnlockAdapter mqtt) {
		this.users = users;
		this.rides = rides;
		this.periods = periods;
		this.bicycles = bicycles;
		this.mqtt = mqtt;
	}

	@Transactional
	RideLockView lock(Long userId) {
		Bicycle bicycle = lockActiveRideBicycle(userId);
		if (bicycle.getLockState() == Bicycle.LockState.LOCKED) {
			return viewOf(bicycle);
		}
		MqttUnlockAdapter.Result result = mqtt.lock(bicycle.getFleetId(), UUID.randomUUID());
		if (result == null || result.status() != MqttUnlockAdapter.Status.COMPLETED) {
			throw new RideConflict("LOCK_FAILED", "Não foi possível bloquear temporariamente a bicicleta.");
		}
		bicycle.setLockState(Bicycle.LockState.LOCKED);
		return viewOf(bicycle);
	}

	@Transactional
	RideLockView unlock(Long userId) {
		Bicycle bicycle = lockActiveRideBicycle(userId);
		if (bicycle.getBatteryPercent() != null
				&& bicycle.getBatteryPercent().compareTo(CRITICAL_BATTERY_PERCENT) <= 0) {
			throw new RideConflict("CRITICAL_BATTERY",
					"Bateria crítica (5% ou menos): o desbloqueio foi impedido por segurança.");
		}
		if (bicycle.getLockState() == Bicycle.LockState.UNLOCKED) {
			return viewOf(bicycle);
		}
		MqttUnlockAdapter.Result result = mqtt.unlock(bicycle.getFleetId(), UUID.randomUUID());
		if (result == null || result.status() != MqttUnlockAdapter.Status.COMPLETED) {
			throw new RideConflict("UNLOCK_FAILED", "Não foi possível desbloquear a bicicleta.");
		}
		bicycle.setLockState(Bicycle.LockState.UNLOCKED);
		return viewOf(bicycle);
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
