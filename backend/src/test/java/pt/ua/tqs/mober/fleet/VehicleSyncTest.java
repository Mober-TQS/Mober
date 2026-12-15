package pt.ua.tqs.mober.fleet;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.support.TransactionOperations;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Envio das ordens fora da thread da telemetria. A thread de envio é uma lista que o teste corre quando quer. */
@ExtendWith(MockitoExtension.class)
class VehicleSyncTest {

	private static final String BIKE = "bike-1";
	private static final MqttUnlockAdapter.Result COMPLETED =
			new MqttUnlockAdapter.Result(MqttUnlockAdapter.Status.COMPLETED, null);

	@Mock BicycleRepository bicycles;
	@Mock MqttUnlockAdapter mqtt;

	private final List<Runnable> sendingThread = new ArrayList<>();
	private final Hub hub = new Hub("hub-forum", "Fórum", new BigDecimal("40.6412"), new BigDecimal("-8.6501"), 4);
	private final Bicycle bicycle = new Bicycle(BIKE, hub);
	private VehicleSync sync;

	@BeforeEach
	void setUp() {
		sync = new VehicleSync(bicycles, mqtt, TransactionOperations.withoutTransaction(), sendingThread::add);
	}

	private void runSendingThread() {
		List<Runnable> tasks = List.copyOf(sendingThread);
		sendingThread.clear();
		tasks.forEach(Runnable::run);
	}

	@Test
	void failedRepairBlocksPickupUntilTheNextReadingRetriesSuccessfully() {
		UUID id = UUID.randomUUID();
		bicycle.setBatteryPercent(BigDecimal.valueOf(90));
		bicycle.registerFault("BRAKE_WEAR", Instant.now(), id);
		bicycle.setFaultBlocked(true);
		bicycle.setFaultBlocked(false);
		when(bicycles.findByFleetId(BIKE)).thenReturn(Optional.of(bicycle));
		when(bicycles.findByFleetIdForUpdate(BIKE)).thenReturn(Optional.of(bicycle));
		when(mqtt.send(BIKE, VehicleOrder.clearFault(id))).thenReturn(
				new MqttUnlockAdapter.Result(MqttUnlockAdapter.Status.UNKNOWN, "TIMEOUT"), COMPLETED);
		sync.faultChanged(new BicycleMaintenance.FaultChanged(BIKE));
		runSendingThread();
		assertThat(bicycle.isEligibleForBooking(BigDecimal.valueOf(75))).isFalse();
		sync.reconcile(new TelemetryReading(BIKE, BigDecimal.valueOf(90), Instant.now(), UUID.randomUUID(),
				null, null, Bicycle.LockState.LOCKED, hub.getIdentifier(), false, "BRAKE_WEAR", id));
		runSendingThread();
		verify(mqtt, times(2)).send(BIKE, VehicleOrder.clearFault(id));
		verify(mqtt, never()).send(BIKE, VehicleOrder.CHARGE_ON);
		assertThat(bicycle.isEligibleForBooking(BigDecimal.valueOf(75))).isTrue();
	}

	@Test
	void lateConfirmationCannotReleaseAnotherRepair() {
		UUID first = UUID.randomUUID();
		Instant at = Instant.now();
		bicycle.registerFault("FLAT_TIRE", at, first);
		bicycle.registerFault("FLAT_TIRE", at.plusSeconds(1), UUID.randomUUID());
		bicycle.confirmRepair(first);
		assertThat(bicycle.repairPending()).isTrue();
		bicycle.registerFault(null, at.plusSeconds(2), null);
		assertThat(bicycle.isUseBlocked()).isFalse();
	}

	@Test
	void returnBlocksPickupUntilTheCorrectParkingIsConfirmed() {
		bicycle.setBatteryPercent(BigDecimal.valueOf(90));
		bicycle.returnToHub(hub);
		var order = VehicleOrder.parkAt(hub, bicycle.movementVersion());
		when(bicycles.findByFleetId(BIKE)).thenReturn(Optional.of(bicycle));
		when(bicycles.findByFleetIdForUpdate(BIKE)).thenReturn(Optional.of(bicycle));
		when(mqtt.send(BIKE, order)).thenReturn(null, COMPLETED);
		sync.returned(new RideReturnService.Returned(BIKE));
		runSendingThread();
		bicycle.confirmParking(bicycle.movementVersion() - 1, hub.getIdentifier());
		bicycle.confirmParking(bicycle.movementVersion(), "other");
		assertThat(bicycle.isEligibleForBooking(BigDecimal.valueOf(75))).isFalse();
		sync.reconcile(new TelemetryReading(BIKE, BigDecimal.valueOf(90), Instant.now(), UUID.randomUUID(),
				null, null, Bicycle.LockState.LOCKED, hub.getIdentifier(), true, null));
		runSendingThread();
		verify(mqtt, times(2)).send(BIKE, order);
		assertThat(bicycle.isEligibleForBooking(BigDecimal.valueOf(75))).isTrue();
	}

	private static TelemetryReading riding() {
		return new TelemetryReading(BIKE, BigDecimal.valueOf(80), Instant.parse("2026-12-15T10:00:00Z"),
				UUID.randomUUID(), null, null, Bicycle.LockState.UNLOCKED, null, false, null);
	}

	@Test
	void sendsTheMissingOrdersOnlyOnTheSendingThread() {
		when(bicycles.findByFleetId(BIKE)).thenReturn(Optional.of(bicycle));
		when(mqtt.send(anyString(), any())).thenReturn(COMPLETED);

		sync.reconcile(riding());
		verifyNoInteractions(mqtt, bicycles);
		runSendingThread();

		verify(mqtt).send(BIKE, VehicleOrder.parkAt(hub, 0));
		verify(mqtt).send(BIKE, VehicleOrder.CHARGE_ON);
	}

	/** O estado lê-se na altura do envio: entre a leitura e o envio a bicicleta pode ter sido levantada. */
	@Test
	void aBicyclePickedUpMeanwhileIsNotParked() {
		when(bicycles.findByFleetId(BIKE)).thenReturn(Optional.of(bicycle));

		sync.reconcile(riding());
		bicycle.setStatus(BicycleStatus.EM_USO);
		runSendingThread();

		verifyNoInteractions(mqtt);
	}

	@Test
	void whileABicycleWaitsForItsTurnItsNextReadingsDoNotPileUp() {
		when(bicycles.findByFleetId(BIKE)).thenReturn(Optional.of(bicycle));
		when(mqtt.send(anyString(), any())).thenReturn(COMPLETED);

		sync.reconcile(riding());
		sync.reconcile(riding());
		assertThat(sendingThread).hasSize(1);
		runSendingThread();

		sync.reconcile(riding());
		assertThat(sendingThread).hasSize(1);
	}

	@Test
	void latestReadingReplacesQueuedWork() {
		when(bicycles.findByFleetId(BIKE)).thenReturn(Optional.of(bicycle));
		sync.reconcile(riding());
		sync.reconcile(new TelemetryReading(BIKE, BigDecimal.TEN, Instant.now(), UUID.randomUUID(),
				null, null, Bicycle.LockState.LOCKED, hub.getIdentifier(), true, null));
		runSendingThread();
		verifyNoInteractions(mqtt);
		assertThat(sendingThread).isEmpty();
	}

	@Test
	void slowBikeDoesNotBlockAnotherBikeOrAllowOverlappingCommands() throws InterruptedException {
		var slow = new CountDownLatch(1);
		var release = new CountDownLatch(1);
		var other = new CountDownLatch(1);
		var next = new CountDownLatch(1);
		var second = new Bicycle("bike-2", hub);
		bicycle.setFaultBlocked(true);
		second.setFaultBlocked(true);
		bicycle.replaceBattery(90, Instant.now());
		when(bicycles.findByFleetId(BIKE)).thenReturn(Optional.of(bicycle));
		when(bicycles.findByFleetId("bike-2")).thenReturn(Optional.of(second));
		when(mqtt.send(BIKE, VehicleOrder.CHARGE_OFF)).thenAnswer(call -> {
			slow.countDown();
			release.await(10, TimeUnit.SECONDS);
			return COMPLETED;
		});
		when(mqtt.send("bike-2", VehicleOrder.CHARGE_OFF)).thenAnswer(call -> {
			other.countDown();
			return COMPLETED;
		});
		when(mqtt.send(BIKE, VehicleOrder.setBattery(bicycle))).thenAnswer(call -> {
			next.countDown();
			return COMPLETED;
		});
		var parallel = new VehicleSync(bicycles, mqtt, TransactionOperations.withoutTransaction(), 2);
		try {
			parallel.faultChanged(new BicycleMaintenance.FaultChanged(BIKE));
			assertThat(slow.await(5, TimeUnit.SECONDS)).isTrue();
			parallel.batteryChanged(new FleetService.BatteryChanged(BIKE));
			parallel.faultChanged(new BicycleMaintenance.FaultChanged("bike-2"));
			assertThat(other.await(5, TimeUnit.SECONDS)).isTrue();
			assertThat(next.getCount()).isOne();
			release.countDown();
			assertThat(next.await(5, TimeUnit.SECONDS)).isTrue();
		} finally {
			release.countDown();
			parallel.stop();
		}
	}

	@Test
	void whenAnOrderFailsTheOthersWaitForTheNextReading() {
		when(bicycles.findByFleetId(BIKE)).thenReturn(Optional.of(bicycle));
		when(mqtt.send(anyString(), any()))
				.thenReturn(new MqttUnlockAdapter.Result(MqttUnlockAdapter.Status.UNKNOWN, "COMMUNICATION_FAILURE"));

		sync.reconcile(riding());
		runSendingThread();
		verify(mqtt, times(1)).send(anyString(), any());

		sync.reconcile(riding());
		runSendingThread();
		verify(mqtt, times(2)).send(BIKE, VehicleOrder.parkAt(hub, 0));
		verify(mqtt, never()).send(BIKE, VehicleOrder.CHARGE_ON);
	}

	@Test
	void anUnexpectedErrorDoesNotBlockTheNextReadings() {
		when(bicycles.findByFleetId(BIKE)).thenThrow(new IllegalStateException("base de dados em baixo"));

		sync.reconcile(riding());
		assertThatCode(this::runSendingThread).doesNotThrowAnyException();
		sync.reconcile(riding());

		assertThat(sendingThread).hasSize(1);
	}

	@Test
	void anUnknownBicycleIsIgnored() {
		when(bicycles.findByFleetId(BIKE)).thenReturn(Optional.empty());

		sync.reconcile(riding());
		runSendingThread();

		verifyNoInteractions(mqtt);
	}
}
