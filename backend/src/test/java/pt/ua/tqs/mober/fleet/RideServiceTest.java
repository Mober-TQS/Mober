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
	RideRepository rides;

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
	void pickingUpStartsARideAndTakesTheBicycleOutOfTheHub() {
		theCourierHasAnActiveReservation();
		when(rides.save(any())).thenAnswer(call -> call.getArgument(0));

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
		when(rides.save(any())).thenAnswer(call -> call.getArgument(0));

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
		verify(rides, never()).save(any());
	}

	@Test
	void withoutAnActiveReservationThereIsNothingToPickUp() {
		when(users.findByIdForUpdate(COURIER_ID)).thenReturn(Optional.of(courier));
		when(rides.findByActiveUserId(COURIER_ID)).thenReturn(Optional.empty());
		when(reservations.findActiveBicycleFleetId(COURIER_ID)).thenReturn(Optional.empty());

		assertThatThrownBy(() -> serviceAt(RESERVED_AT).pickUp(COURIER_ID))
				.isInstanceOfSatisfying(RideConflict.class,
						conflict -> assertThat(conflict.code()).isEqualTo("NO_ACTIVE_RESERVATION"));

		verify(rides, never()).save(any());
	}

	@Test
	void aReservationThatExpiredWhileWaitingForTheBicycleIsRefused() {
		when(users.findByIdForUpdate(COURIER_ID)).thenReturn(Optional.of(courier));
		when(rides.findByActiveUserId(COURIER_ID)).thenReturn(Optional.empty());
		when(reservations.findActiveBicycleFleetId(COURIER_ID)).thenReturn(Optional.of(BIKE));
		when(bicycles.findByFleetIdForUpdate(BIKE)).thenReturn(Optional.of(bicycle));
		when(reservations.findByActiveUserId(COURIER_ID)).thenReturn(Optional.empty());

		assertThatThrownBy(() -> serviceAt(DEADLINE).pickUp(COURIER_ID))
				.isInstanceOfSatisfying(RideConflict.class,
						conflict -> assertThat(conflict.code()).isEqualTo("RESERVATION_EXPIRED"));

		verify(rides, never()).save(any());
	}

	@Test
	void aCourierWithAnOpenRideCannotPickUpAnotherBicycle() {
		when(users.findByIdForUpdate(COURIER_ID)).thenReturn(Optional.of(courier));
		when(rides.findByActiveUserId(COURIER_ID))
				.thenReturn(Optional.of(new Ride(courier, bicycle, reservation, hub, RESERVED_AT)));

		assertThatThrownBy(() -> serviceAt(RESERVED_AT).pickUp(COURIER_ID))
				.isInstanceOfSatisfying(RideConflict.class,
						conflict -> assertThat(conflict.code()).isEqualTo("RIDE_ALREADY_OPEN"));

		verifyNoInteractions(reservations, bicycles);
	}

	@Test
	void aBicycleWithAFaultCannotBePickedUp() {
		theCourierHasAnActiveReservation();
		bicycle.setFaultBlocked(true);

		assertThatThrownBy(() -> serviceAt(RESERVED_AT).pickUp(COURIER_ID))
				.isInstanceOfSatisfying(RideConflict.class,
						conflict -> assertThat(conflict.code()).isEqualTo("BICYCLE_NOT_AVAILABLE"));

		assertThat(bicycle.getStatus()).isEqualTo(BicycleStatus.RESERVADA);
		verify(rides, never()).save(any());
	}

	private void theCourierHasAnActiveReservation() {
		when(users.findByIdForUpdate(COURIER_ID)).thenReturn(Optional.of(courier));
		when(rides.findByActiveUserId(COURIER_ID)).thenReturn(Optional.empty());
		when(reservations.findActiveBicycleFleetId(COURIER_ID)).thenReturn(Optional.of(BIKE));
		when(bicycles.findByFleetIdForUpdate(BIKE)).thenReturn(Optional.of(bicycle));
		when(reservations.findByActiveUserId(COURIER_ID)).thenReturn(Optional.of(reservation));
	}

	private RideService serviceAt(Instant now) {
		return new RideService(rides, reservations, bicycles, users, Clock.fixed(now, ZoneOffset.UTC));
	}
}
