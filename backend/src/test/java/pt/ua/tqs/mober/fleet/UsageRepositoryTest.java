package pt.ua.tqs.mober.fleet;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jpa.test.autoconfigure.TestEntityManager;

import pt.ua.tqs.mober.user.Role;
import pt.ua.tqs.mober.user.User;
import pt.ua.tqs.mober.user.UserRepository;

import static org.assertj.core.api.Assertions.assertThat;

/** O que o levantamento e o fim da viagem deixam gravado (BR-EST08-02 e BR-EST08-07). */
@DataJpaTest
class UsageRepositoryTest {

	private static final Instant NOW = Instant.parse("2026-12-10T10:00:00Z");

	@Autowired
	UsageRepository usages;

	@Autowired
	UsagePeriodRepository periods;

	@Autowired
	ReservationRepository reservations;

	@Autowired
	BicycleRepository bicycles;

	@Autowired
	UserRepository users;

	@Autowired
	TestEntityManager entityManager;

	private User courier;
	private Hub hub;
	private Long reservationId;

	@BeforeEach
	void aReservedBicycle() {
		courier = entityManager.persist(new User("André", "andre@mober.test", "hash", Role.COURIER));
		hub = entityManager.persist(new Hub("hub-forum", "Fórum", new BigDecimal("40.6"), new BigDecimal("-8.6"), 3));
		Bicycle bicycle = entityManager.persist(new Bicycle("mober-bike-0001", hub));
		reservationId = entityManager.persist(new Reservation(courier, bicycle, NOW)).getId();
		bicycle.setStatus(BicycleStatus.RESERVADA);
		entityManager.flush();
		entityManager.clear();
	}

	@Test
	void pickingUpSavesTheUsageAndItsPeriodFreesTheSlotAndFulfilsTheReservation() {
		pickUp();

		Usage usage = usages.findByActiveUserId(courier.getId()).orElseThrow();
		assertThat(usage.getStatus()).isEqualTo(Usage.Status.ATIVA);
		assertThat(usage.getStartedAt()).isEqualTo(NOW);
		assertThat(usage.getReturnDueAt()).isEqualTo(NOW.plus(Duration.ofHours(10)));
		UsagePeriod period = periods.findOpenByCourier(courier.getId()).orElseThrow();
		assertThat(period.getUsage().getId()).isEqualTo(usage.getId());
		assertThat(period.getReservation().getId()).isEqualTo(reservationId);
		assertThat(period.getPickupHub().getIdentifier()).isEqualTo("hub-forum");
		assertThat(period.getBicycle().getStatus()).isEqualTo(BicycleStatus.EM_USO);
		assertThat(bicycles.countByCurrentHub(hub)).isZero();
		assertThat(reservations.findById(reservationId).orElseThrow().getStatus())
				.isEqualTo(Reservation.Status.LEVANTADA);
		assertThat(reservations.findByActiveUserId(courier.getId())).isEmpty();
	}

	@Test
	void aFaultClosesTheUsageAndThePeriodButKeepsThemInTheHistory() {
		pickUp();
		Instant reportedAt = NOW.plusSeconds(600);

		new BicycleMaintenance(bicycles, periods, users).endRideForFault(courier.getId(), reportedAt);
		entityManager.flush();
		entityManager.clear();

		assertThat(usages.findByActiveUserId(courier.getId())).isEmpty();
		assertThat(periods.findOpenByCourier(courier.getId())).isEmpty();
		assertThat(usages.findAll()).singleElement().satisfies(usage -> {
			assertThat(usage.getStatus()).isEqualTo(Usage.Status.CONCLUIDA);
			assertThat(usage.getEndedAt()).isEqualTo(reportedAt);
		});
		assertThat(periods.findAll()).singleElement()
				.satisfies(period -> assertThat(period.getEndedAt()).isEqualTo(reportedAt));
		Bicycle bicycle = bicycles.findByFleetId("mober-bike-0001").orElseThrow();
		assertThat(bicycle.getStatus()).isEqualTo(BicycleStatus.SUSPEITA_AVARIA);
		assertThat(bicycle.isFaultBlocked()).isTrue();
	}

	private void pickUp() {
		new RideService(usages, periods, reservations, bicycles, users, org.mockito.Mockito.mock(PickupAttemptRepository.class), new UsageProperties(Duration.ofHours(10)),
				Clock.fixed(NOW, ZoneOffset.UTC)).pickUp(courier.getId());
		entityManager.flush();
		entityManager.clear();
	}
}
