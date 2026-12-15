package pt.ua.tqs.mober.fleet;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;

import pt.ua.tqs.mober.user.Role;
import pt.ua.tqs.mober.user.User;
import pt.ua.tqs.mober.user.UserRepository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RideLockServiceTest {

	private static final Long USER_ID = 7L;
	private static final String BIKE_ID = "bike-1";

	@Mock UserRepository users;
	@Mock UsageRepository rides;
	@Mock UsagePeriodRepository periods;
	@Mock BicycleRepository bicycles;
	@Mock MqttUnlockAdapter mqtt;

	private RideLockService service;
	private User courier;
	private Hub hub;
	private Bicycle bicycle;
	private Usage ride;
	private UsagePeriod period;

	@BeforeEach
	void setUp() {
		service = new RideLockService(users, rides, periods, bicycles, mqtt, TransactionOperations.withoutTransaction());
		courier = new User("Estafeta", "courier@mober.test", "hash", Role.COURIER);
		hub = new Hub("hub-1", "Hub 1", BigDecimal.ZERO, BigDecimal.ZERO, 4);
		bicycle = new Bicycle(BIKE_ID, hub);
		bicycle.setStatus(BicycleStatus.EM_USO);
		bicycle.setLockState(Bicycle.LockState.UNLOCKED);
		bicycle.setBatteryPercent(new BigDecimal("60.00"));
		ride = org.mockito.Mockito.mock(Usage.class);
		period = new UsagePeriod(ride, bicycle, null, hub, Instant.parse("2026-12-10T10:00:00Z"));
	}

	private void stubActiveRide() {
		when(users.findByIdForUpdate(USER_ID)).thenReturn(Optional.of(courier));
		when(rides.findByActiveUserId(USER_ID)).thenReturn(Optional.of(ride));
		when(ride.getId()).thenReturn(11L);
		when(periods.findByActiveUsageId(11L)).thenReturn(Optional.of(period));
		when(bicycles.findByFleetIdForUpdate(BIKE_ID)).thenReturn(Optional.of(bicycle));
	}

	@Test
	void lockSendsMqttLockAndUpdatesLockStateKeepingBikeInUse() {
		stubActiveRide();
		when(mqtt.lock(eq(BIKE_ID), any(UUID.class)))
				.thenReturn(new MqttUnlockAdapter.Result(MqttUnlockAdapter.Status.COMPLETED, null));

		RideLockService.RideLockView view = service.lock(USER_ID);

		assertThat(view.bicycleFleetId()).isEqualTo(BIKE_ID);
		assertThat(view.bicycleStatus()).isEqualTo("EM_USO");
		assertThat(view.lockState()).isEqualTo("LOCKED");
		assertThat(bicycle.getStatus()).isEqualTo(BicycleStatus.EM_USO);
		assertThat(bicycle.getLockState()).isEqualTo(Bicycle.LockState.LOCKED);
	}

	@Test
	void lockIsIdempotentWhenAlreadyLocked() {
		bicycle.setLockState(Bicycle.LockState.LOCKED);
		stubActiveRide();

		RideLockService.RideLockView view = service.lock(USER_ID);

		assertThat(view.lockState()).isEqualTo("LOCKED");
		verifyNoInteractions(mqtt);
	}

	@Test
	void lockThrowsNotFoundWhenCourierHasNoActiveRide() {
		when(users.findByIdForUpdate(USER_ID)).thenReturn(Optional.of(courier));
		when(rides.findByActiveUserId(USER_ID)).thenReturn(Optional.empty());

		assertThatThrownBy(() -> service.lock(USER_ID))
				.isInstanceOf(RideNotFound.class)
				.hasMessageContaining("viagem ativa");
		verifyNoInteractions(mqtt);
	}

	@Test
	void lockThrowsConflictWhenBicycleIsNotInUse() {
		bicycle.setStatus(BicycleStatus.DISPONIVEL);
		stubActiveRide();

		assertThatThrownBy(() -> service.lock(USER_ID))
				.isInstanceOf(RideConflict.class)
				.hasMessageContaining("utilização");
		verifyNoInteractions(mqtt);
	}

	@ParameterizedTest
	@EnumSource(names = { "REJECTED", "FAILED", "UNKNOWN" })
	void lockThrowsConflictAndPreservesStateWhenMqttDoesNotComplete(MqttUnlockAdapter.Status status) {
		stubActiveRide();
		when(mqtt.lock(eq(BIKE_ID), any(UUID.class)))
				.thenReturn(new MqttUnlockAdapter.Result(status, "ERR"));

		assertThatThrownBy(() -> service.lock(USER_ID))
				.isInstanceOf(RideConflict.class)
				.hasMessageContaining("bloquear");
		assertThat(bicycle.getLockState()).isEqualTo(Bicycle.LockState.UNLOCKED);
	}

	@Test
	void unlockSendsMqttUnlockAndUpdatesLockStateWhenBatteryAboveCritical() {
		bicycle.setLockState(Bicycle.LockState.LOCKED);
		bicycle.setBatteryPercent(new BigDecimal("5.01"));
		stubActiveRide();
		when(mqtt.unlock(eq(BIKE_ID), any(UUID.class)))
				.thenReturn(new MqttUnlockAdapter.Result(MqttUnlockAdapter.Status.COMPLETED, null));

		RideLockService.RideLockView view = service.unlock(USER_ID);

		assertThat(view.bicycleStatus()).isEqualTo("EM_USO");
		assertThat(view.lockState()).isEqualTo("UNLOCKED");
		assertThat(bicycle.getLockState()).isEqualTo(Bicycle.LockState.UNLOCKED);
		verify(mqtt).unlock(eq(BIKE_ID), any(UUID.class));
	}

	@Test
	void unlockAllowsWhenBatteryIsNull() {
		bicycle.setLockState(Bicycle.LockState.LOCKED);
		bicycle.setBatteryPercent(null);
		stubActiveRide();
		when(mqtt.unlock(eq(BIKE_ID), any(UUID.class)))
				.thenReturn(new MqttUnlockAdapter.Result(MqttUnlockAdapter.Status.COMPLETED, null));

		RideLockService.RideLockView view = service.unlock(USER_ID);

		assertThat(view.lockState()).isEqualTo("UNLOCKED");
	}

	@ParameterizedTest
	@ValueSource(strings = { "5.00", "4.99", "0.00" })
	void unlockRejectsImmediatelyWithoutMqttWhenBatteryIsAtOrBelowFivePercent(String battery) {
		bicycle.setLockState(Bicycle.LockState.LOCKED);
		bicycle.setBatteryPercent(new BigDecimal(battery));
		stubActiveRide();

		assertThatThrownBy(() -> service.unlock(USER_ID))
				.isInstanceOf(RideConflict.class)
				.hasMessageContaining("Bateria crítica");
		assertThat(bicycle.getLockState()).isEqualTo(Bicycle.LockState.LOCKED);
		verifyNoInteractions(mqtt);
	}

	@Test
	void unlockIsIdempotentWhenAlreadyUnlocked() {
		bicycle.setLockState(Bicycle.LockState.UNLOCKED);
		stubActiveRide();

		RideLockService.RideLockView view = service.unlock(USER_ID);

		assertThat(view.lockState()).isEqualTo("UNLOCKED");
		verifyNoInteractions(mqtt);
	}

	@ParameterizedTest
	@EnumSource(names = { "REJECTED", "FAILED", "UNKNOWN" })
	void unlockThrowsConflictWhenMqttDoesNotComplete(MqttUnlockAdapter.Status status) {
		bicycle.setLockState(Bicycle.LockState.LOCKED);
		stubActiveRide();
		when(mqtt.unlock(eq(BIKE_ID), any(UUID.class)))
				.thenReturn(new MqttUnlockAdapter.Result(status, "FAULT"));

		assertThatThrownBy(() -> service.unlock(USER_ID))
				.isInstanceOf(RideConflict.class)
				.hasMessageContaining("desbloquear");
		assertThat(bicycle.getLockState()).isEqualTo(Bicycle.LockState.LOCKED);
	}

	@Test
	void unlockThrowsVehicleFaultConflictWhenMqttRejectsWithVehicleFault() {
		bicycle.setLockState(Bicycle.LockState.LOCKED);
		stubActiveRide();
		when(mqtt.unlock(eq(BIKE_ID), any(UUID.class)))
				.thenReturn(new MqttUnlockAdapter.Result(MqttUnlockAdapter.Status.REJECTED, "VEHICLE_FAULT"));

		assertThatThrownBy(() -> service.unlock(USER_ID))
				.isInstanceOf(RideConflict.class)
				.satisfies(ex -> assertThat(((RideConflict) ex).code()).isEqualTo("VEHICLE_FAULT"))
				.hasMessage("Não foi possível desbloquear a bicicleta devido a uma avaria. Reporta a avaria.");
		assertThat(bicycle.getLockState()).isEqualTo(Bicycle.LockState.LOCKED);
	}

	@Test
	void lockCompletesTransactionBeforeCallingMqtt() {
		List<String> events = new ArrayList<>();
		RideLockService trackedService = new RideLockService(users, rides, periods, bicycles, mqtt,
				recordingTransactions(events));
		stubActiveRide();
		when(mqtt.lock(eq(BIKE_ID), any(UUID.class))).thenAnswer(inv -> {
			events.add("mqtt:lock");
			return new MqttUnlockAdapter.Result(MqttUnlockAdapter.Status.COMPLETED, null);
		});

		trackedService.lock(USER_ID);

		assertThat(events).containsExactly("tx:start", "tx:end", "mqtt:lock", "tx:start", "tx:end");
	}

	@Test
	void unlockCompletesTransactionBeforeCallingMqtt() {
		List<String> events = new ArrayList<>();
		RideLockService trackedService = new RideLockService(users, rides, periods, bicycles, mqtt,
				recordingTransactions(events));
		bicycle.setLockState(Bicycle.LockState.LOCKED);
		stubActiveRide();
		when(mqtt.unlock(eq(BIKE_ID), any(UUID.class))).thenAnswer(inv -> {
			events.add("mqtt:unlock");
			return new MqttUnlockAdapter.Result(MqttUnlockAdapter.Status.COMPLETED, null);
		});

		trackedService.unlock(USER_ID);

		assertThat(events).containsExactly("tx:start", "tx:end", "mqtt:unlock", "tx:start", "tx:end");
	}

	private static TransactionOperations recordingTransactions(List<String> events) {
		return new TransactionOperations() {
			@Override
			public <T> T execute(TransactionCallback<T> action) {
				events.add("tx:start");
				try {
					return TransactionOperations.withoutTransaction().execute(action);
				} finally {
					events.add("tx:end");
				}
			}
		};
	}
}
