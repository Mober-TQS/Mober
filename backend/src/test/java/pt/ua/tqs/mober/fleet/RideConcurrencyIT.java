package pt.ua.tqs.mober.fleet;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.RepeatedTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

import pt.ua.tqs.mober.TestDatabaseConfig;
import pt.ua.tqs.mober.user.Role;
import pt.ua.tqs.mober.user.User;
import pt.ua.tqs.mober.user.UserRepository;

import static org.assertj.core.api.Assertions.assertThat;

/** O levantamento em PostgreSQL, com pedidos em simultâneo (BR-EST08-01 e BR-EST08-03). */
@SpringBootTest
@Import(TestDatabaseConfig.class)
class RideConcurrencyIT {

	@Autowired
	RideService service;

	@Autowired
	ReservationService reservationService;

	@Autowired
	RideRepository rides;

	@Autowired
	ReservationRepository reservations;

	@Autowired
	BicycleRepository bicycles;

	@Autowired
	HubRepository hubs;

	@Autowired
	UserRepository users;

	private User courier;
	private Bicycle bicycle;

	@BeforeEach
	void setUp() {
		clean();
		courier = users.save(new User("Estafeta", "ride-race@example.org", "hash", Role.COURIER));
		Hub hub = hubs.save(new Hub("hub-ride", "Viagens", new BigDecimal("40.6"), new BigDecimal("-8.6"), 2));
		bicycle = new Bicycle("bike-ride", hub);
		bicycle.setStatus(BicycleStatus.RESERVADA);
		bicycle = bicycles.save(bicycle);
	}

	/** As viagens primeiro: referem as reservas, que outros testes apagam. */
	@AfterEach
	void clean() {
		rides.deleteAll();
		reservations.deleteAll();
		bicycles.deleteAll();
		hubs.deleteAll();
		users.deleteAll();
	}

	@RepeatedTest(3)
	void aDoubleClickStartsOnlyOneRide() throws Exception {
		reservations.save(new Reservation(courier, bicycle, Instant.now()));

		var results = race(() -> service.pickUp(courier.getId()), () -> service.pickUp(courier.getId()));

		assertThat(results).hasAtLeastOneElementOfType(RideService.RideView.class)
				.hasAtLeastOneElementOfType(RideConflict.class);
		assertThat(rides.count()).isEqualTo(1);
	}

	@RepeatedTest(3)
	void pickingUpWhileTheReservationExpiresLeavesTheBicycleFree() throws Exception {
		Instant longAgo = Instant.now().minus(Duration.ofMinutes(31));
		Long reservation = reservations.save(new Reservation(courier, bicycle, longAgo)).getId();

		var results = race(() -> service.pickUp(courier.getId()), () -> {
			reservationService.expire(reservation);
			return "expirada";
		});

		assertThat(results).hasAtLeastOneElementOfType(RideConflict.class).contains("expirada");
		assertThat(rides.count()).isZero();
		assertThat(reservations.findById(reservation).orElseThrow().getStatus())
				.isEqualTo(Reservation.Status.EXPIRADA);
		assertThat(bicycles.findByFleetId("bike-ride").orElseThrow().getStatus())
				.isEqualTo(BicycleStatus.DISPONIVEL);
	}

	/** O resultado de cada ação, ou a exceção que a impediu. */
	private static List<Object> race(Callable<Object> first, Callable<Object> second) throws Exception {
		CyclicBarrier start = new CyclicBarrier(2);
		var running = Stream.of(first, second)
				.map(action -> CompletableFuture.supplyAsync(() -> {
					try {
						start.await(10, TimeUnit.SECONDS);
						return action.call();
					} catch (Exception e) {
						return (Object) e;
					}
				}))
				.toList();
		return List.of(running.get(0).get(30, TimeUnit.SECONDS), running.get(1).get(30, TimeUnit.SECONDS));
	}
}
