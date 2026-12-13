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
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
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

	@Mock
	BicycleRepository bicycles;

	@Mock
	UsagePeriodRepository usagePeriods;

	@Mock
	TelemetryReceiptRepository receipts;

	private FleetTelemetry telemetry;

	@BeforeEach
	void setUp() {
		telemetry = new FleetTelemetry(bicycles, usagePeriods, Clock.fixed(NOW, ZoneOffset.UTC), receipts);
	}

	private final Bicycle bicycle = new Bicycle(BIKE, new Hub("hub-forum", "Forum Aveiro", BigDecimal.ONE,
			BigDecimal.ONE, 8));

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

		// Second position (~1 km north) adds Haversine distance
		boolean secondApplied = telemetry.record(
				new TelemetryReading(BIKE, BigDecimal.valueOf(84), LAST.plusSeconds(30), UUID.randomUUID(), 40.6495, -8.6538));
		assertThat(secondApplied).isTrue();
		BigDecimal expectedDelta = FleetTelemetry.haversineKm(40.6405, -8.6538, 40.6495, -8.6538);
		assertThat(expectedDelta).isGreaterThan(BigDecimal.valueOf(0.9));
		assertThat(expectedDelta.scale()).isEqualTo(4);
		assertThat(period.getDistanceKm()).isEqualByComparingTo(expectedDelta);
		assertThat(bicycle.getLastLat()).isEqualTo(40.6495);
		assertThat(bicycle.getLastPositionAt()).isEqualTo(LAST.plusSeconds(30));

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
}
