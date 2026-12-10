package pt.ua.tqs.mober.fleet;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import pt.ua.tqs.mober.user.Role;
import pt.ua.tqs.mober.user.User;
import pt.ua.tqs.mober.user.UserRepository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Regras do levantamento (BR-EST08-01 a BR-EST08-03), sem base de dados e com o relógio fixo. */
@ExtendWith(MockitoExtension.class)
class RideServiceTest {

	private static final Instant RESERVED_AT = Instant.parse("2026-12-10T10:00:00Z");
	private static final Instant DEADLINE = RESERVED_AT.plus(Duration.ofMinutes(30));
	private static final Long COURIER_ID = 1L;
	private static final String BIKE = "mober-bike-0001";

	@Mock
	UsageRepository usages;

	@Mock
	UsagePeriodRepository periods;

	@Mock
	ReservationRepository reservations;

	@Mock
	BicycleRepository bicycles;

	@Mock
	UserRepository users;

	private User courier;
	private Hub hub;
	private Bicycle bicycle;
	private Reservation reservation;

	@BeforeEach
	void aReservedBicycle() {
		courier = new User("André", "andre@mober.test", "hash", Role.COURIER);
		ReflectionTestUtils.setField(courier, "id", COURIER_ID);
		hub = new Hub("hub-forum", "Fórum", new BigDecimal("40.6"), new BigDecimal("-8.6"), 3);
		bicycle = new Bicycle(BIKE, hub);
		ReflectionTestUtils.setField(bicycle, "id", 10L);
		reservation = new Reservation(courier, bicycle, RESERVED_AT);
		bicycle.setStatus(BicycleStatus.RESERVADA);
	}

	@Test
	void pickingUpStartsAUsageWithTenHoursToReturnAndAPeriodForThatBicycle() {
		theCourierHasAnActiveReservation();
		savingWorks();
		Instant pickedUpAt = RESERVED_AT.plusSeconds(60);

		serviceAt(pickedUpAt).pickUp(COURIER_ID);

		ArgumentCaptor<Usage> usage = ArgumentCaptor.forClass(Usage.class);
		verify(usages).save(usage.capture());
		assertThat(usage.getValue().getUser()).isSameAs(courier);
		assertThat(usage.getValue().getStatus()).isEqualTo(Usage.Status.ATIVA);
		assertThat(usage.getValue().getStartedAt()).isEqualTo(pickedUpAt);
		assertThat(usage.getValue().getReturnDueAt()).isEqualTo(pickedUpAt.plus(Duration.ofHours(10)));
		assertThat(usage.getValue().getEndedAt()).isNull();
		ArgumentCaptor<UsagePeriod> period = ArgumentCaptor.forClass(UsagePeriod.class);
		verify(periods).save(period.capture());
		assertThat(period.getValue().getUsage()).isSameAs(usage.getValue());
		assertThat(period.getValue().getBicycle()).isSameAs(bicycle);
		assertThat(period.getValue().getReservation()).isSameAs(reservation);
		assertThat(period.getValue().getPickupHub()).isSameAs(hub);
		assertThat(period.getValue().getStartedAt()).isEqualTo(pickedUpAt);
		assertThat(period.getValue().getEndedAt()).isNull();
	}

	@Test
	void pickingUpStartsARideAndTakesTheBicycleOutOfTheHub() {
		theCourierHasAnActiveReservation();
		savingWorks();

		RideService.RideView ride = serviceAt(RESERVED_AT.plusSeconds(60)).pickUp(COURIER_ID);

		assertThat(ride.bicycleFleetId()).isEqualTo(BIKE);
		assertThat(ride.hub().identifier()).isEqualTo("hub-forum");
		assertThat(ride.startedAt()).isEqualTo(RESERVED_AT.plusSeconds(60));
		assertThat(bicycle.getStatus()).isEqualTo(BicycleStatus.EM_USO);
		assertThat(bicycle.getCurrentHub()).isNull();
		assertThat(reservation.getStatus()).isEqualTo(Reservation.Status.LEVANTADA);
	}

	@Test
	void theLastMillisecondOfTheReservationStillCounts() {
		theCourierHasAnActiveReservation();
		savingWorks();

		serviceAt(DEADLINE.minusMillis(1)).pickUp(COURIER_ID);

		assertThat(bicycle.getStatus()).isEqualTo(BicycleStatus.EM_USO);
	}

	@Test
	void atTheDeadlineTheReservationHasExpiredAndTheBicycleIsFreed() {
		theCourierHasAnActiveReservation();

		assertThatThrownBy(() -> serviceAt(DEADLINE).pickUp(COURIER_ID))
				.isInstanceOfSatisfying(RideConflict.class,
						conflict -> assertThat(conflict.code()).isEqualTo("RESERVATION_EXPIRED"));

		assertThat(reservation.getStatus()).isEqualTo(Reservation.Status.EXPIRADA);
		assertThat(bicycle.getStatus()).isEqualTo(BicycleStatus.DISPONIVEL);
		assertThat(bicycle.getCurrentHub()).isSameAs(hub);
		verify(usages, never()).save(any());
		verifyNoInteractions(periods);
	}

	@Test
	void withoutAnActiveReservationThereIsNothingToPickUp() {
		when(users.findByIdForUpdate(COURIER_ID)).thenReturn(Optional.of(courier));
		when(usages.findByActiveUserId(COURIER_ID)).thenReturn(Optional.empty());
		when(reservations.findActiveBicycleFleetId(COURIER_ID)).thenReturn(Optional.empty());

		assertThatThrownBy(() -> serviceAt(RESERVED_AT).pickUp(COURIER_ID))
				.isInstanceOfSatisfying(RideConflict.class,
						conflict -> assertThat(conflict.code()).isEqualTo("NO_ACTIVE_RESERVATION"));

		verify(usages, never()).save(any());
		verifyNoInteractions(periods);
	}

	@Test
	void aReservationThatExpiredWhileWaitingForTheBicycleIsRefused() {
		when(users.findByIdForUpdate(COURIER_ID)).thenReturn(Optional.of(courier));
		when(usages.findByActiveUserId(COURIER_ID)).thenReturn(Optional.empty());
		when(reservations.findActiveBicycleFleetId(COURIER_ID)).thenReturn(Optional.of(BIKE));
		when(bicycles.findByFleetIdForUpdate(BIKE)).thenReturn(Optional.of(bicycle));
		when(reservations.findByActiveUserId(COURIER_ID)).thenReturn(Optional.empty());

		assertThatThrownBy(() -> serviceAt(DEADLINE).pickUp(COURIER_ID))
				.isInstanceOfSatisfying(RideConflict.class,
						conflict -> assertThat(conflict.code()).isEqualTo("RESERVATION_EXPIRED"));

		verify(usages, never()).save(any());
		verifyNoInteractions(periods);
	}

	@Test
	void aCourierWithAnOpenRideCannotPickUpAnotherBicycle() {
		when(users.findByIdForUpdate(COURIER_ID)).thenReturn(Optional.of(courier));
		when(usages.findByActiveUserId(COURIER_ID))
				.thenReturn(Optional.of(new Usage(courier, RESERVED_AT, Duration.ofHours(10))));

		assertThatThrownBy(() -> serviceAt(RESERVED_AT).pickUp(COURIER_ID))
				.isInstanceOfSatisfying(RideConflict.class,
						conflict -> assertThat(conflict.code()).isEqualTo("RIDE_ALREADY_OPEN"));

		verifyNoInteractions(periods, reservations, bicycles);
	}

	@Test
	void aBicycleWithAFaultCannotBePickedUp() {
		theCourierHasAnActiveReservation();
		bicycle.setFaultBlocked(true);

		assertThatThrownBy(() -> serviceAt(RESERVED_AT).pickUp(COURIER_ID))
				.isInstanceOfSatisfying(RideConflict.class,
						conflict -> assertThat(conflict.code()).isEqualTo("BICYCLE_NOT_AVAILABLE"));

		assertThat(bicycle.getStatus()).isEqualTo(BicycleStatus.RESERVADA);
		verify(usages, never()).save(any());
		verifyNoInteractions(periods);
	}

	private void theCourierHasAnActiveReservation() {
		when(users.findByIdForUpdate(COURIER_ID)).thenReturn(Optional.of(courier));
		when(usages.findByActiveUserId(COURIER_ID)).thenReturn(Optional.empty());
		when(reservations.findActiveBicycleFleetId(COURIER_ID)).thenReturn(Optional.of(BIKE));
		when(bicycles.findByFleetIdForUpdate(BIKE)).thenReturn(Optional.of(bicycle));
		when(reservations.findByActiveUserId(COURIER_ID)).thenReturn(Optional.of(reservation));
	}

	private void savingWorks() {
		when(usages.save(any())).thenAnswer(call -> call.getArgument(0));
		when(periods.save(any())).thenAnswer(call -> call.getArgument(0));
	}

	private RideService serviceAt(Instant now) {
		return new RideService(usages, periods, reservations, bicycles, users,
				new UsageProperties(Duration.ofHours(10)), Clock.fixed(now, ZoneOffset.UTC));
	}
}
