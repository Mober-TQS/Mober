package pt.ua.tqs.mober.fleet;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import static org.mockito.Mockito.*;

class BatteryTelemetryServiceTest {
    private final BicycleRepository bicycles = mock(BicycleRepository.class);
    private final UsagePeriodRepository periods = mock(UsagePeriodRepository.class);
    private final Bicycle bicycle = mock(Bicycle.class);
    private final UsagePeriod period = mock(UsagePeriod.class);
    private final Instant now = Instant.parse("2026-01-01T10:00:10Z");
    private BatteryTelemetryService service;

    @BeforeEach
    void setup() {
        service = new BatteryTelemetryService(bicycles, periods, Clock.fixed(now, ZoneOffset.UTC));
        when(bicycles.findByFleetIdForUpdate("bike-1")).thenReturn(Optional.of(bicycle));
        when(bicycle.getStatus()).thenReturn(BicycleStatus.EM_USO);
        when(bicycle.getId()).thenReturn(1L);
        when(periods.findByActiveBicycleId(1L)).thenReturn(Optional.of(period));
        when(period.getStartedAt()).thenReturn(now.minusSeconds(30));
    }

    @Test
    void acceptsNewerReadingAndRoundsToDatabasePrecision() {
        when(bicycle.getBatteryUpdatedAt()).thenReturn(now.minusSeconds(10));
        service.record("bike-1", new BigDecimal("15.126"), now);
        verify(bicycle).setBatteryPercent(new BigDecimal("15.13"));
        verify(bicycle).setBatteryUpdatedAt(now);
    }

    @Test
    void ignoresDuplicatesOlderReadingAndReadingBeforeRide() {
        when(bicycle.getBatteryUpdatedAt()).thenReturn(now.minusSeconds(5));
        service.record("bike-1", BigDecimal.TEN, now.minusSeconds(5));
        service.record("bike-1", BigDecimal.TEN, now.minusSeconds(6));
        service.record("bike-1", BigDecimal.TEN, now.minusSeconds(31));
        verify(bicycle, never()).setBatteryPercent(any());
    }

    @Test
    void ignoresFutureInvalidAndBicycleNotInActivePeriod() {
        service.record("bike-1", BigDecimal.TEN, now.plusSeconds(6));
        service.record("bike-1", new BigDecimal("101"), now);
        when(periods.findByActiveBicycleId(1L)).thenReturn(Optional.empty());
        service.record("bike-1", BigDecimal.TEN, now);
        verify(bicycle, never()).setBatteryPercent(any());
    }
}
