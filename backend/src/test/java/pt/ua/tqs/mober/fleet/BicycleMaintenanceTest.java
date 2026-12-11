package pt.ua.tqs.mober.fleet;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import pt.ua.tqs.mober.user.Role;
import pt.ua.tqs.mober.user.User;
import pt.ua.tqs.mober.user.UserRepository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** O que uma avaria reportada faz à viagem e à bicicleta (BR-EST08-06 e BR-EST08-07). */
@ExtendWith(MockitoExtension.class)
class BicycleMaintenanceTest {

	private static final Instant PICKED_UP_AT = Instant.parse("2026-12-10T10:00:00Z");
	private static final Instant REPORTED_AT = PICKED_UP_AT.plusSeconds(600);
	private static final Long COURIER_ID = 1L;
	private static final String BIKE = "mober-bike-0001";

	@Mock
	BicycleRepository bicycles;

	@Mock
	UsagePeriodRepository periods;

	@Mock
	UserRepository users;

	@InjectMocks
	BicycleMaintenance maintenance;

	@Test
	void aFaultEndsTheRideAndTakesTheBicycleOutOfService() {
		User courier = new User("André", "andre@mober.test", "hash", Role.COURIER);
		Hub hub = new Hub("hub-forum", "Fórum", new BigDecimal("40.6"), new BigDecimal("-8.6"), 3);
		Bicycle bicycle = new Bicycle(BIKE, hub);
		Usage usage = new Usage(courier, PICKED_UP_AT, Duration.ofHours(10));
		Reservation reservation = new Reservation(courier, bicycle, PICKED_UP_AT);
		reservation.pickUp();
		UsagePeriod period = new UsagePeriod(usage, bicycle, reservation, hub, PICKED_UP_AT);
		bicycle.setStatus(BicycleStatus.EM_USO);
		bicycle.setCurrentHub(null);
		when(periods.findOpenBicycleFleetId(COURIER_ID)).thenReturn(Optional.of(BIKE));
		when(bicycles.findByFleetIdForUpdate(BIKE)).thenReturn(Optional.of(bicycle));
		when(periods.findOpenByCourier(COURIER_ID)).thenReturn(Optional.of(period));

		Optional<BicycleMaintenance.EndedRide> ended = maintenance.endRideForFault(COURIER_ID, REPORTED_AT);

		assertThat(ended).contains(new BicycleMaintenance.EndedRide(bicycle, period));
		assertThat(period.getEndedAt()).isEqualTo(REPORTED_AT);
		assertThat(usage.getEndedAt()).isEqualTo(REPORTED_AT);
		assertThat(usage.getStatus()).isEqualTo(Usage.Status.CONCLUIDA);
		assertThat(bicycle.getStatus()).isEqualTo(BicycleStatus.SUSPEITA_AVARIA);
		assertThat(bicycle.isFaultBlocked()).isTrue();
		assertThat(bicycle.getCurrentHub()).isNull();
	}

	@Test
	void withoutAnOpenRideNoBicycleIsTouched() {
		when(periods.findOpenBicycleFleetId(COURIER_ID)).thenReturn(Optional.empty());

		assertThat(maintenance.endRideForFault(COURIER_ID, REPORTED_AT)).isEmpty();

		verifyNoInteractions(bicycles);
	}
}
