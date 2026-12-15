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

import pt.ua.tqs.mober.pricing.Pricing;
import pt.ua.tqs.mober.pricing.PricingService;
import pt.ua.tqs.mober.user.Role;
import pt.ua.tqs.mober.user.User;
import pt.ua.tqs.mober.user.UserRepository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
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
	ReservationRepository reservations;

	@Mock
	BicycleRepository bicycles;

	@Mock
	UserRepository users;

	@Mock
	PickupAttemptRepository attempts;

	@Mock
	PricingService pricing;

	@Mock
	DepositAuthorizationRepository deposits;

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
		reservation = new Reservation(courier, bicycle, RESERVED_AT, new BigDecimal("0.07"));
		ReflectionTestUtils.setField(reservation, "id", 20L);
		bicycle.setBatteryPercent(new BigDecimal("90"));
		bicycle.setStatus(BicycleStatus.RESERVADA);
	}

    @Test
    void reservedPickupProtectsTheBicycleWithoutStartingUsageBeforeUnlock() {
        theCourierHasAnActiveReservation();
        var key = java.util.UUID.randomUUID();

        assertThat(serviceAt(RESERVED_AT.plusSeconds(60)).prepareReserved(key, COURIER_ID)).isEqualTo(20L);

        assertThat(bicycle.heldForPickup(key.toString())).isTrue();
        assertThat(reservation.getStatus()).isEqualTo(Reservation.Status.ATIVA);
        verify(usages, never()).save(any());
    }

    @Test
    void reservedPickupRechecksBatteryBeforeCreatingAnAttempt() {
        theCourierHasAnActiveReservation();
        bicycle.setBatteryPercent(new BigDecimal("74"));

        assertThatThrownBy(() -> serviceAt(RESERVED_AT.plusSeconds(60)).prepareReserved(java.util.UUID.randomUUID(), COURIER_ID))
                .isInstanceOfSatisfying(RideConflict.class,
                        conflict -> assertThat(conflict.code()).isEqualTo("BICYCLE_NOT_AVAILABLE"));
        assertThat(bicycle.hasPendingPickup()).isFalse();
        verify(attempts, never()).saveAndFlush(any());
    }

	@Test
	void theLastMillisecondOfTheReservationStillCounts() {
		theCourierHasAnActiveReservation();

		serviceAt(DEADLINE.minusMillis(1)).prepareReserved(java.util.UUID.randomUUID(), COURIER_ID);

		assertThat(bicycle.hasPendingPickup()).isTrue();
	}

	@Test
	void atTheDeadlineTheReservationHasExpiredAndTheBicycleIsFreed() {
		theCourierHasAnActiveReservation();

		assertThatThrownBy(() -> serviceAt(DEADLINE).prepareReserved(java.util.UUID.randomUUID(), COURIER_ID))
				.isInstanceOfSatisfying(RideConflict.class,
						conflict -> assertThat(conflict.code()).isEqualTo("RESERVATION_EXPIRED"));

		assertThat(reservation.getStatus()).isEqualTo(Reservation.Status.EXPIRADA);
		assertThat(bicycle.getStatus()).isEqualTo(BicycleStatus.DISPONIVEL);
		assertThat(bicycle.getCurrentHub()).isSameAs(hub);
		verify(usages, never()).save(any());
	}

	@Test
	void withoutAnActiveReservationThereIsNothingToPickUp() {
		when(users.findByIdForUpdate(COURIER_ID)).thenReturn(Optional.of(courier));
		when(usages.findByActiveUserId(COURIER_ID)).thenReturn(Optional.empty());
		when(reservations.findActiveBicycleFleetId(COURIER_ID)).thenReturn(Optional.empty());

		assertThatThrownBy(() -> serviceAt(RESERVED_AT).prepareReserved(java.util.UUID.randomUUID(), COURIER_ID))
				.isInstanceOfSatisfying(RideConflict.class,
						conflict -> assertThat(conflict.code()).isEqualTo("NO_ACTIVE_RESERVATION"));

		verify(usages, never()).save(any());
	}

	@Test
	void aCourierWithAnOpenRideCannotPickUpAnotherBicycle() {
		when(users.findByIdForUpdate(COURIER_ID)).thenReturn(Optional.of(courier));
		when(usages.findByActiveUserId(COURIER_ID))
				.thenReturn(Optional.of(new Usage(courier, RESERVED_AT, Duration.ofHours(10))));

		assertThatThrownBy(() -> serviceAt(RESERVED_AT).prepareReserved(java.util.UUID.randomUUID(), COURIER_ID))
				.isInstanceOfSatisfying(RideConflict.class,
						conflict -> assertThat(conflict.code()).isEqualTo("RIDE_ALREADY_OPEN"));

		verifyNoInteractions(reservations, bicycles);
	}

	@Test
	void aBicycleWithAFaultCannotBePickedUp() {
		theCourierHasAnActiveReservation();
		bicycle.setFaultBlocked(true);

		assertThatThrownBy(() -> serviceAt(RESERVED_AT).prepareReserved(java.util.UUID.randomUUID(), COURIER_ID))
				.isInstanceOfSatisfying(RideConflict.class,
						conflict -> assertThat(conflict.code()).isEqualTo("BICYCLE_NOT_AVAILABLE"));

		assertThat(bicycle.getStatus()).isEqualTo(BicycleStatus.RESERVADA);
		verify(usages, never()).save(any());
	}

	private void theCourierHasAnActiveReservation() {
		when(users.findByIdForUpdate(COURIER_ID)).thenReturn(Optional.of(courier));
		when(usages.findByActiveUserId(COURIER_ID)).thenReturn(Optional.empty());
		when(reservations.findActiveBicycleFleetId(COURIER_ID)).thenReturn(Optional.of(BIKE));
		when(bicycles.findByFleetIdForUpdate(BIKE)).thenReturn(Optional.of(bicycle));
		when(reservations.findByActiveUserId(COURIER_ID)).thenReturn(Optional.of(reservation));
		// Reserva sem caução autorizada: o levantamento usa a caução em vigor (só lida quando chega a prender)
		lenient().when(pricing.current()).thenReturn(new Pricing(new BigDecimal("10.00"), new BigDecimal("0.07")));
	}

    private PickupPreparationService serviceAt(Instant now) {
        return new PickupPreparationService(users, bicycles, usages, reservations, attempts,
                new FleetProperties(new BigDecimal("75")), Clock.fixed(now, ZoneOffset.UTC), pricing, deposits);
    }
}
