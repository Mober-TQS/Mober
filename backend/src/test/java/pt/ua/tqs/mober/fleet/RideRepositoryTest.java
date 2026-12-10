package pt.ua.tqs.mober.fleet;

import java.math.BigDecimal;
import java.time.Clock;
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
class RideRepositoryTest {

	private static final Instant NOW = Instant.parse("2026-12-10T10:00:00Z");

	@Autowired
	RideRepository rides;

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
	void pickingUpSavesTheRideFreesTheSlotAndFulfilsTheReservation() {
		new RideService(rides, reservations, bicycles, users, Clock.fixed(NOW, ZoneOffset.UTC)).pickUp(courier.getId());
		entityManager.flush();
		entityManager.clear();

		Ride ride = rides.findByActiveUserId(courier.getId()).orElseThrow();
		assertThat(ride.getStartedAt()).isEqualTo(NOW);
		assertThat(ride.getStartHub().getIdentifier()).isEqualTo("hub-forum");
		assertThat(ride.getBicycle().getStatus()).isEqualTo(BicycleStatus.EM_USO);
		assertThat(bicycles.countByCurrentHub(hub)).isZero();
		assertThat(reservations.findById(reservationId).orElseThrow().getStatus())
				.isEqualTo(Reservation.Status.LEVANTADA);
		assertThat(reservations.findByActiveUserId(courier.getId())).isEmpty();
	}

	@Test
	void aFaultClosesTheRideButKeepsItInTheHistory() {
		new RideService(rides, reservations, bicycles, users, Clock.fixed(NOW, ZoneOffset.UTC)).pickUp(courier.getId());
		entityManager.flush();
		entityManager.clear();

		new BicycleMaintenance(bicycles, rides, users).endRideForFault(courier.getId(), NOW.plusSeconds(600));
		entityManager.flush();
		entityManager.clear();

		assertThat(rides.findByActiveUserId(courier.getId())).isEmpty();
		assertThat(rides.findAll()).singleElement()
				.satisfies(ride -> assertThat(ride.getEndedAt()).isEqualTo(NOW.plusSeconds(600)));
		Bicycle bicycle = bicycles.findByFleetId("mober-bike-0001").orElseThrow();
		assertThat(bicycle.getStatus()).isEqualTo(BicycleStatus.SUSPEITA_AVARIA);
		assertThat(bicycle.isFaultBlocked()).isTrue();
	}
}
