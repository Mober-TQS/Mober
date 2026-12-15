package pt.ua.tqs.mober.fleet;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import pt.ua.tqs.mober.user.Role;
import pt.ua.tqs.mober.user.User;
import pt.ua.tqs.mober.user.UserRepository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * O que uma avaria reportada faz à viagem e à bicicleta (BR-EST08-06 e BR-EST08-07), e como a bicicleta reparada
 * volta ao serviço (BR-MAN-14, BR-MAN-16).
 */
@ExtendWith(MockitoExtension.class)
class BicycleMaintenanceTest {

	private static final Instant PICKED_UP_AT = Instant.parse("2026-12-10T10:00:00Z");
	private static final Instant REPORTED_AT = PICKED_UP_AT.plusSeconds(600);
	private static final Long COURIER_ID = 1L;
	private static final String BIKE = "mober-bike-0001";

	@Mock
	BicycleRepository bicycles;

	@Mock
	FaultOccurrenceRepository occurrences;

	@Mock
	UsagePeriodRepository periods;

	@Mock
	UserRepository users;

	@Mock
	FleetService fleet;

	@Mock
	ReservationRepository reservations;

	@Mock
	PaymentService payments;

	@Mock
	SimulatedDepositService deposits;

	@Mock
	private org.springframework.context.ApplicationEventPublisher events;

	@InjectMocks
	BicycleMaintenance maintenance;

	@Test
	void aFaultEndsTheRideAndTakesTheBicycleOutOfService() {
		User courier = new User("André", "andre@mober.test", "hash", Role.COURIER);
		Hub hub = new Hub("hub-forum", "Fórum", new BigDecimal("40.6"), new BigDecimal("-8.6"), 3);
		Bicycle bicycle = new Bicycle(BIKE, hub);
		Usage usage = new Usage(courier, PICKED_UP_AT, Duration.ofHours(10));
		Reservation reservation = new Reservation(courier, bicycle, PICKED_UP_AT, new BigDecimal("0.07"));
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

	// ---- devolver ao serviço (BR-MAN-14, BR-MAN-16) ----

	@Test
	void aRepairedBicycleInAHubStaysThereWithoutTheFaultBlock() {
		Bicycle bicycle = blockedBicycle(BicycleStatus.DISPONIVEL);

		maintenance.returnToService(bicycle, "outro-hub");

		assertThat(bicycle.isFaultBlocked()).isFalse();
		assertThat(bicycle.getStatus()).isEqualTo(BicycleStatus.DISPONIVEL);
		verifyNoInteractions(fleet);
	}

	@ParameterizedTest
	@EnumSource(names = { "MANUTENCAO", "SUSPEITA_AVARIA" })
	void aRepairedBicycleOutsideAHubBecomesAvailableInTheChosenHub(BicycleStatus status) {
		Bicycle bicycle = blockedBicycle(status);

		maintenance.returnToService(bicycle, "hub-forum");

		verify(fleet).placeInHub(bicycle, "hub-forum");
		assertThat(bicycle.getStatus()).isEqualTo(BicycleStatus.DISPONIVEL);
		assertThat(bicycle.isFaultBlocked()).isFalse();
	}

	@ParameterizedTest
	@NullAndEmptySource
	@ValueSource(strings = " ")
	void aBicycleOutsideAHubDoesNotReturnWithoutAHub(String hub) {
		Bicycle bicycle = blockedBicycle(BicycleStatus.MANUTENCAO);

		assertThatThrownBy(() -> maintenance.returnToService(bicycle, hub))
				.isInstanceOf(FleetException.InvalidRequest.class);

		assertThat(bicycle.getStatus()).isEqualTo(BicycleStatus.MANUTENCAO);
		assertThat(bicycle.isFaultBlocked()).isTrue();
		verifyNoInteractions(fleet);
	}

	@ParameterizedTest
	@EnumSource(names = { "RESERVADA", "RETIRADA" })
	void closingATicketDoesNotTouchABicycleInAnotherState(BicycleStatus status) {
		Bicycle bicycle = blockedBicycle(status);

		maintenance.returnToService(bicycle, "hub-forum");

		assertThat(bicycle.getStatus()).isEqualTo(status);
		assertThat(bicycle.isFaultBlocked()).isTrue();
		assertThat(bicycle.getCurrentHub()).isNull();
		verifyNoInteractions(fleet);
	}

	/** Um aviso não pára a viagem, por isso o ticket pode ser fechado antes da devolução (SCRUM-300). */
	@Test
	void aTicketClosedDuringTheRideOnlyRemovesTheFaultBlock() {
		Bicycle bicycle = blockedBicycle(BicycleStatus.EM_USO);

		maintenance.returnToService(bicycle, "hub-forum");

		assertThat(bicycle.isFaultBlocked()).isFalse();
		assertThat(bicycle.getStatus()).isEqualTo(BicycleStatus.EM_USO);
		verifyNoInteractions(fleet);
	}

	@Test
	void delayedCriticalFaultStopsAwaitingConfirmationAfterRepair() {
		Bicycle bicycle = blockedBicycle(BicycleStatus.EM_USO);
		var fault = new VehicleFault(BIKE, "BATTERY_OVERHEAT", true, REPORTED_AT, java.util.UUID.randomUUID());
		var entry = new FaultOccurrence(1L, fault);
		entry.awaitConfirmation(2L);
		when(occurrences.findByBicycleIdAndAwaitingPeriodIdIsNotNull(bicycle.getId()))
				.thenReturn(java.util.List.of(entry));

		maintenance.returnToService(bicycle, "hub-forum");

		assertThat(entry.awaitsConfirmationOf(fault)).isFalse();
		assertThat(bicycle.getStatus()).isEqualTo(BicycleStatus.EM_USO);
	}

	/** Uma bicicleta com impedimento por avaria; fora de um hub, a não ser que esteja DISPONIVEL. */
	private static Bicycle blockedBicycle(BicycleStatus status) {
		Bicycle bicycle = new Bicycle(BIKE, new Hub("hub-forum", "Fórum", new BigDecimal("40.6"), new BigDecimal("-8.6"), 3));
		bicycle.setStatus(status);
		if (status != BicycleStatus.DISPONIVEL) {
			bicycle.setCurrentHub(null);
		}
		bicycle.setFaultBlocked(true);
		return bicycle;
	}
}
