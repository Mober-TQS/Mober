package pt.ua.tqs.mober.fleet;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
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

	@Mock
	BicycleRepository bicycles;

	@InjectMocks
	FleetTelemetry telemetry;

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
	void aReadingOfAnUnknownBicycleIsIgnored() {
		when(bicycles.findByFleetIdForUpdate("desconhecida")).thenReturn(Optional.empty());

		assertThat(telemetry.record(new TelemetryReading("desconhecida", BigDecimal.TEN, LAST))).isFalse();
	}
}
