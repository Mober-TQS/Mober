package pt.ua.tqs.mober.fleet;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** A telemetria reflete-se na bateria e, por ela, na elegibilidade para reserva. */
@ExtendWith(MockitoExtension.class)
class FleetTelemetryTest {

	private static final String BIKE = "mober-bike-0001";
	private static final BigDecimal MIN_BATTERY = BigDecimal.valueOf(75);
	private static final Instant LAST = Instant.parse("2026-12-10T10:00:00Z");

	/** Relógio fixo do backend, um minuto depois da última leitura registada. */
	private static final Instant NOW = LAST.plusSeconds(60);

	/** Velocidade máxima plausível configurada nos testes (mober.telemetry.max-speed-kmh). */
	private static final double MAX_SPEED_KMH = 45;

	@Mock
	BicycleRepository bicycles;

	@Mock
	UsagePeriodRepository usagePeriods;

	@Mock
	TelemetryReceiptRepository receipts;

	private FleetTelemetry telemetry;

	@BeforeEach
	void setUp() {
		telemetry = new FleetTelemetry(bicycles, usagePeriods, Clock.fixed(NOW, ZoneOffset.UTC), receipts, MAX_SPEED_KMH);
	}

	private final Bicycle bicycle = new Bicycle(BIKE, new Hub("hub-forum", "Forum Aveiro", BigDecimal.ONE,
			BigDecimal.ONE, 8));

	@Test
	void olderBatteryCannotUndoASwapButItsLockReadingStillApplies() {
		when(bicycles.findByFleetIdForUpdate(BIKE)).thenReturn(Optional.of(bicycle));
		bicycle.replaceBattery(95, LAST);
		var stale = new TelemetryReading(BIKE, BigDecimal.TEN, LAST.plusSeconds(5), UUID.randomUUID(),
				null, null, Bicycle.LockState.LOCKED, "hub-forum", true, null);
		assertThat(telemetry.record(stale)).isTrue();
		assertThat(bicycle.getBatteryPercent()).isEqualByComparingTo("95");
		assertThat(bicycle.getLockState()).isEqualTo(Bicycle.LockState.LOCKED);
		assertThat(bicycle.getBatteryUpdatedAt()).isEqualTo(LAST);
		assertThat(VehicleOrder.missing(bicycle, stale)).containsExactly(VehicleOrder.setBattery(bicycle));
		var confirmed = new TelemetryReading(BIKE, new BigDecimal("95.25"), NOW, UUID.randomUUID(),
				null, null, Bicycle.LockState.LOCKED, "hub-forum", true, null, null, 1);
		assertThat(telemetry.record(confirmed)).isTrue();
		assertThat(bicycle.getBatteryPercent()).isEqualByComparingTo("95.25");
		assertThat(VehicleOrder.missing(bicycle, confirmed)).isEmpty();
	}

	@Test
	void aNewReadingUpdatesTheBatteryAndALowOneMakesTheBicycleNotEligible() {
		bicycle.setBatteryPercent(BigDecimal.valueOf(90));
		bicycle.setBatteryUpdatedAt(LAST);
		when(bicycles.findByFleetIdForUpdate(BIKE)).thenReturn(Optional.of(bicycle));

		boolean applied = telemetry.record(new TelemetryReading(BIKE, new BigDecimal("74.5"), LAST.plusSeconds(10)));

		assertThat(applied).isTrue();
		assertThat(bicycle.getBatteryPercent()).isEqualByComparingTo("74.5");
		assertThat(bicycle.getBatteryUpdatedAt()).isEqualTo(LAST.plusSeconds(10));
		assertThat(bicycle.isEligibleForBooking(MIN_BATTERY)).isFalse();
	}

	@Test
	void theFirstReadingOfABicycleWithoutBatteryMakesItEligible() {
		when(bicycles.findByFleetIdForUpdate(BIKE)).thenReturn(Optional.of(bicycle));

		telemetry.record(new TelemetryReading(BIKE, BigDecimal.valueOf(95), LAST));

		assertThat(bicycle.isEligibleForBooking(MIN_BATTERY)).isTrue();
	}

	@ParameterizedTest
	@ValueSource(longs = { 0, -10 })
	void aReadingThatIsNotNewerThanTheLastIsIgnored(long secondsAfterLast) {
		bicycle.setBatteryPercent(BigDecimal.valueOf(90));
		bicycle.setBatteryUpdatedAt(LAST);
		when(bicycles.findByFleetIdForUpdate(BIKE)).thenReturn(Optional.of(bicycle));

		boolean applied = telemetry.record(
				new TelemetryReading(BIKE, BigDecimal.TEN, LAST.plusSeconds(secondsAfterLast)));

		assertThat(applied).isFalse();
		assertThat(bicycle.getBatteryPercent()).isEqualByComparingTo("90");
	}

	@Test
	void aReadingUpToOneMinuteAheadOfTheBackendClockIsAccepted() {
		when(bicycles.findByFleetIdForUpdate(BIKE)).thenReturn(Optional.of(bicycle));

		boolean applied = telemetry.record(new TelemetryReading(BIKE, BigDecimal.TEN, NOW.plusSeconds(60)));

		assertThat(applied).isTrue();
	}

	@ParameterizedTest
	@ValueSource(strings = { "2026-12-10T10:02:01Z", "2100-01-01T00:00:00Z" })
	void aReadingMoreThanOneMinuteInTheFutureIsIgnored(Instant future) {
		bicycle.setBatteryPercent(BigDecimal.valueOf(90));
		bicycle.setBatteryUpdatedAt(LAST);
		when(bicycles.findByFleetIdForUpdate(BIKE)).thenReturn(Optional.of(bicycle));

		boolean applied = telemetry.record(new TelemetryReading(BIKE, BigDecimal.TEN, future));

		assertThat(applied).isFalse();
		assertThat(bicycle.getBatteryPercent()).isEqualByComparingTo("90");
		assertThat(bicycle.getBatteryUpdatedAt()).isEqualTo(LAST);
	}

	@Test
	void aBatteryJustBelowTheMinimumIsNotRoundedUpToEligible() {
		when(bicycles.findByFleetIdForUpdate(BIKE)).thenReturn(Optional.of(bicycle));

		telemetry.record(new TelemetryReading(BIKE, new BigDecimal("74.999"), NOW));

		assertThat(bicycle.getBatteryPercent()).isEqualByComparingTo("74.99");
		assertThat(bicycle.isEligibleForBooking(MIN_BATTERY)).isFalse();
	}

	@ParameterizedTest
	@EnumSource(value = BicycleStatus.class, names = { "RESERVADA", "EM_USO", "SUSPEITA_AVARIA", "MANUTENCAO" })
	void aReadingUpdatesBatteryRegardlessOfBicycleStatus(BicycleStatus status) {
		bicycle.setStatus(status);
		if (status == BicycleStatus.EM_USO || status == BicycleStatus.MANUTENCAO) {
			bicycle.setCurrentHub(null);
		}
		when(bicycles.findByFleetIdForUpdate(BIKE)).thenReturn(Optional.of(bicycle));

		boolean applied = telemetry.record(new TelemetryReading(BIKE, BigDecimal.valueOf(80), NOW));

		assertThat(applied).isTrue();
		assertThat(bicycle.getBatteryPercent()).isEqualByComparingTo("80");
		assertThat(bicycle.getBatteryUpdatedAt()).isEqualTo(NOW);
		assertThat(bicycle.isEligibleForBooking(MIN_BATTERY)).isFalse();
	}

	@Test
	void aReadingOfAnUnknownBicycleIsIgnored() {
		when(bicycles.findByFleetIdForUpdate("desconhecida")).thenReturn(Optional.empty());

		assertThat(telemetry.record(new TelemetryReading("desconhecida", BigDecimal.TEN, LAST))).isFalse();
	}

	@Test
	void aReadingWithLockStateUpdatesTheBicycleAndNullPreservesIt() {
		when(bicycles.findByFleetIdForUpdate(BIKE)).thenReturn(Optional.of(bicycle));

		telemetry.record(new TelemetryReading(BIKE, BigDecimal.valueOf(80), LAST,
				java.util.UUID.randomUUID(), Bicycle.LockState.LOCKED));
		assertThat(bicycle.getLockState()).isEqualTo(Bicycle.LockState.LOCKED);

		telemetry.record(new TelemetryReading(BIKE, BigDecimal.valueOf(79), NOW,
				java.util.UUID.randomUUID(), null));
		assertThat(bicycle.getLockState()).isEqualTo(Bicycle.LockState.LOCKED);
	}

	@Test
	void duplicateMessageIdIsIgnoredIdempotently() {
		UUID dupId = UUID.randomUUID();
		when(bicycles.findByFleetIdForUpdate(BIKE)).thenReturn(Optional.of(bicycle));
		when(receipts.existsById(new TelemetryReceipt.Key(bicycle.getId(), dupId))).thenReturn(true);

		boolean applied = telemetry.record(
				new TelemetryReading(BIKE, BigDecimal.valueOf(50), NOW, dupId, 40.6405, -8.6538));

		assertThat(applied).isFalse();
		verifyNoInteractions(usagePeriods);
		verify(receipts, never()).save(any());
	}

	@Test
	void gpsTelemetryDuringActivePeriodAccumulatesHaversineDistanceAndRecordsPosition() {
		Hub hub = new Hub("hub-forum", "Forum Aveiro", BigDecimal.ONE, BigDecimal.ONE, 8);
		Usage usage = mock(Usage.class);
		Instant rideStart = LAST.minusSeconds(60);
		UsagePeriod period = new UsagePeriod(usage, bicycle, null, hub, rideStart);

		when(receipts.existsById(any())).thenReturn(false);
		when(bicycles.findByFleetIdForUpdate(BIKE)).thenReturn(Optional.of(bicycle));
		when(usagePeriods.findByActiveBicycleIdForUpdate(bicycle.getId())).thenReturn(Optional.of(period));

		// First position sets anchor without adding distance
		boolean firstApplied = telemetry.record(
				new TelemetryReading(BIKE, BigDecimal.valueOf(85), LAST, UUID.randomUUID(), 40.6405, -8.6538));
		assertThat(firstApplied).isTrue();
		assertThat(bicycle.getLastLat()).isEqualTo(40.6405);
		assertThat(bicycle.getLastLon()).isEqualTo(-8.6538);
		assertThat(bicycle.getLastPositionAt()).isEqualTo(LAST);
		assertThat(period.getDistanceKm()).isEqualByComparingTo("0.0000");

		// Second position (~1 km north, 100 s later: ~36 km/h) adds Haversine distance
		boolean secondApplied = telemetry.record(
				new TelemetryReading(BIKE, BigDecimal.valueOf(84), LAST.plusSeconds(100), UUID.randomUUID(), 40.6495, -8.6538));
		assertThat(secondApplied).isTrue();
		BigDecimal expectedDelta = FleetTelemetry.haversineKm(40.6405, -8.6538, 40.6495, -8.6538);
		assertThat(expectedDelta).isGreaterThan(BigDecimal.valueOf(0.9));
		assertThat(expectedDelta.scale()).isEqualTo(4);
		assertThat(period.getDistanceKm()).isEqualByComparingTo(expectedDelta);
		assertThat(bicycle.getLastLat()).isEqualTo(40.6495);
		assertThat(bicycle.getLastPositionAt()).isEqualTo(LAST.plusSeconds(100));

		// Out-of-order position does not overwrite position or add distance
		boolean staleApplied = telemetry.record(
				new TelemetryReading(BIKE, BigDecimal.valueOf(84), LAST.plusSeconds(15), UUID.randomUUID(), 40.6600, -8.6538));
		assertThat(staleApplied).isFalse();
		assertThat(period.getDistanceKm()).isEqualByComparingTo(expectedDelta);
		assertThat(bicycle.getLastLat()).isEqualTo(40.6495);

		// clearLastPosition resets coordinates
		bicycle.clearLastPosition();
		assertThat(bicycle.getLastLat()).isNull();
		assertThat(bicycle.getLastLon()).isNull();
		assertThat(bicycle.getLastPositionAt()).isNull();

		// end(when, returnHub) sets returnHub
		Hub returnHub = new Hub("hub-ua", "Universidade", BigDecimal.ONE, BigDecimal.ONE, 10);
		period.end(NOW, returnHub);
		assertThat(period.getEndedAt()).isEqualTo(NOW);
		assertThat(period.getReturnHub()).isSameAs(returnHub);
	}

	@Test
	void gpsTelemetryBeforePeriodStartOrWithoutActivePeriodDoesNotAccumulateDistance() {
		Hub hub = new Hub("hub-forum", "Forum Aveiro", BigDecimal.ONE, BigDecimal.ONE, 8);
		Usage usage = mock(Usage.class);
		UsagePeriod period = new UsagePeriod(usage, bicycle, null, hub, LAST.plusSeconds(10));

		when(receipts.existsById(any())).thenReturn(false);
		when(bicycles.findByFleetIdForUpdate(BIKE)).thenReturn(Optional.of(bicycle));
		when(usagePeriods.findByActiveBicycleIdForUpdate(bicycle.getId())).thenReturn(Optional.of(period));

		// Timestamp before period started: battery updates, but position is ignored
		boolean appliedBeforeStart = telemetry.record(
				new TelemetryReading(BIKE, BigDecimal.valueOf(88), LAST, UUID.randomUUID(), 40.6405, -8.6538));
		assertThat(appliedBeforeStart).isTrue();
		assertThat(bicycle.getLastLat()).isNull();
		assertThat(period.getDistanceKm()).isEqualByComparingTo("0");

		// No active period
		when(usagePeriods.findByActiveBicycleIdForUpdate(bicycle.getId())).thenReturn(Optional.empty());
		boolean appliedNoPeriod = telemetry.record(
				new TelemetryReading(BIKE, BigDecimal.valueOf(87), NOW, UUID.randomUUID(), 40.6410, -8.6530));
		assertThat(appliedNoPeriod).isTrue();
		assertThat(bicycle.getLastLat()).isNull();
	}

	private UsagePeriod activePeriodStartedBefore(Instant start) {
		UsagePeriod period = new UsagePeriod(mock(Usage.class), bicycle,
				null, new Hub("hub-forum", "Forum Aveiro", BigDecimal.ONE, BigDecimal.ONE, 8), start);
		when(bicycles.findByFleetIdForUpdate(BIKE)).thenReturn(Optional.of(bicycle));
		when(usagePeriods.findByActiveBicycleIdForUpdate(bicycle.getId())).thenReturn(Optional.of(period));
		return period;
	}

	private boolean position(Instant at, double lat, double lon) {
		return telemetry.record(new TelemetryReading(BIKE, null, at, UUID.randomUUID(), lat, lon));
	}

	@Test
	void plausibleSuccessiveFixesAccumulateTheirDistances() {
		UsagePeriod period = activePeriodStartedBefore(LAST.minusSeconds(60));
		bicycle.setBatteryUpdatedAt(NOW.plusSeconds(60));

		assertThat(position(LAST, 40.6405, -8.6538)).isTrue();
		// ~0.1 km a cada 30 s (~12 km/h), à velocidade de um estafeta
		assertThat(position(LAST.plusSeconds(30), 40.6414, -8.6538)).isTrue();
		assertThat(position(LAST.plusSeconds(60), 40.6423, -8.6538)).isTrue();

		BigDecimal expected = FleetTelemetry.haversineKm(40.6405, -8.6538, 40.6414, -8.6538)
				.add(FleetTelemetry.haversineKm(40.6414, -8.6538, 40.6423, -8.6538));
		assertThat(period.getDistanceKm()).isEqualByComparingTo(expected);
		assertThat(bicycle.getLastLat()).isEqualTo(40.6423);
	}

	@Test
	void aGpsGlitchIsNeitherBilledNorUsedAsTheNextReference() {
		UsagePeriod period = activePeriodStartedBefore(LAST.minusSeconds(60));
		bicycle.setBatteryUpdatedAt(NOW.plusSeconds(60));

		assertThat(position(LAST, 40.6405, -8.6538)).isTrue();
		// Salto para Lisboa (~220 km) em 10 s: impossível de bicicleta
		assertThat(position(LAST.plusSeconds(10), 38.7223, -9.1393)).isFalse();

		assertThat(period.getDistanceKm()).isEqualByComparingTo("0");
		assertThat(bicycle.getLastLat()).isEqualTo(40.6405);
		assertThat(bicycle.getLastLon()).isEqualTo(-8.6538);
		assertThat(bicycle.getLastPositionAt()).isEqualTo(LAST);
		// Só a primeira posição foi aplicada; o salto não fica registado como entregue
		verify(receipts, times(1)).save(any());
	}

	@Test
	void afterAGlitchTheNextValidFixIsMeasuredFromTheLastAcceptedPosition() {
		UsagePeriod period = activePeriodStartedBefore(LAST.minusSeconds(60));
		bicycle.setBatteryUpdatedAt(NOW.plusSeconds(60));

		position(LAST, 40.6405, -8.6538);
		position(LAST.plusSeconds(10), 38.7223, -9.1393);
		assertThat(position(LAST.plusSeconds(20), 40.6411, -8.6538)).isTrue();

		assertThat(period.getDistanceKm())
				.isEqualByComparingTo(FleetTelemetry.haversineKm(40.6405, -8.6538, 40.6411, -8.6538));
		assertThat(bicycle.getLastLat()).isEqualTo(40.6411);
		assertThat(bicycle.getLastPositionAt()).isEqualTo(LAST.plusSeconds(20));
	}

	@Test
	void aFixWithTheSameInstantAsTheLastIsNotBilled() {
		UsagePeriod period = activePeriodStartedBefore(LAST.minusSeconds(60));
		bicycle.setBatteryUpdatedAt(NOW.plusSeconds(60));

		position(LAST, 40.6405, -8.6538);
		assertThat(position(LAST, 40.6406, -8.6538)).isFalse();

		assertThat(period.getDistanceKm()).isEqualByComparingTo("0");
		assertThat(bicycle.getLastLat()).isEqualTo(40.6405);
	}

	@ParameterizedTest
	@ValueSource(doubles = { 0, -1, Double.NaN, Double.POSITIVE_INFINITY })
	void anInvalidMaximumSpeedIsRejected(double maxSpeedKmh) {
		Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
		assertThatThrownBy(() -> new FleetTelemetry(bicycles, usagePeriods, clock, receipts, maxSpeedKmh))
				.isInstanceOf(IllegalArgumentException.class);
	}
}
