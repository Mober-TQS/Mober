package pt.ua.tqs.mober.fleet;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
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
	TelemetryReceiptRepository receipts;

	private FleetTelemetry telemetry;

	@BeforeEach
	void setUp() {
		telemetry = new FleetTelemetry(bicycles, Clock.fixed(NOW, ZoneOffset.UTC), receipts);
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
	void aReadingWithLockStateUpdatesTheBicycleAndNullPreservesIt() {
		when(bicycles.findByFleetIdForUpdate(BIKE)).thenReturn(Optional.of(bicycle));

		telemetry.record(new TelemetryReading(BIKE, BigDecimal.valueOf(80), LAST,
				java.util.UUID.randomUUID(), Bicycle.LockState.LOCKED));
		assertThat(bicycle.getLockState()).isEqualTo(Bicycle.LockState.LOCKED);

		telemetry.record(new TelemetryReading(BIKE, BigDecimal.valueOf(79), NOW,
				java.util.UUID.randomUUID(), null));
		assertThat(bicycle.getLockState()).isEqualTo(Bicycle.LockState.LOCKED);
	}
}
