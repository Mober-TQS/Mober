package pt.ua.tqs.mober.fleet;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

import pt.ua.tqs.mober.TestDatabaseConfig;
import pt.ua.tqs.mober.user.Role;
import pt.ua.tqs.mober.user.User;
import pt.ua.tqs.mober.user.UserRepository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * O levantamento em PostgreSQL, com transações reais e pedidos em simultâneo (BR-EST08-01 e BR-EST08-03). A expiração
 * automática fica adiada para não se antecipar aos testes.
 */
@SpringBootTest(properties = "mober.reservations.expiration-interval-ms=3600000")
@Import({TestDatabaseConfig.class, pt.ua.tqs.mober.fleet.PickupMqttTestConfig.class})
class RideConcurrencyIT {

	@Autowired
	PickupRequestService service;

	@Autowired
	ReservationService reservationService;

	@Autowired
	UsageRepository usages;

	@Autowired
	org.springframework.jdbc.core.JdbcTemplate jdbc;

	@Autowired
	UsagePeriodRepository periods;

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
		bicycle.setBatteryPercent(new BigDecimal("90"));
		bicycle = bicycles.save(bicycle);
	}

	/** Os períodos primeiro: referem as reservas, que outros testes apagam. */
	@AfterEach
	void clean() {
		jdbc.update("delete from maintenance_ticket");
		jdbc.update("delete from fault_report");
		jdbc.update("delete from pickup_command");
		jdbc.update("delete from pickup_attempt");
		jdbc.update("delete from payment");
		jdbc.update("delete from telemetry_receipt");
		periods.deleteAll();
		usages.deleteAll();
		reservations.deleteAll();
		jdbc.update("delete from deposit_authorization");
		bicycles.deleteAll();
		hubs.deleteAll();
		users.deleteAll();
	}

	@RepeatedTest(3)
	void aDoubleClickStartsOnlyOneRide() throws Exception {
		reservations.save(new Reservation(courier, bicycle, Instant.now(), new BigDecimal("0.07")));

		var results = race(() -> pickUp(), () -> pickUp());

		assertThat(results).hasAtLeastOneElementOfType(PickupRequestService.View.class)
				.hasAtLeastOneElementOfType(PickupRequestService.PickupConflict.class);
		assertThat(usages.count()).isEqualTo(1);
		assertThat(periods.count()).isEqualTo(1);
	}

	/** O erro devolvido ao estafeta não pode desfazer a expiração. */
	@Test
	void anExpiredReservationIsRefusedAndTheBicycleIsFreedRightAway() {
		Instant longAgo = Instant.now().minus(Duration.ofMinutes(31));
		Long reservation = reservations.save(new Reservation(courier, bicycle, longAgo, new BigDecimal("0.07"))).getId();

		assertThatThrownBy(this::pickUp)
				.isInstanceOf(PickupRequestService.PickupConflict.class)
				.hasMessage("A tua reserva expirou. Faz uma nova.");

		assertThat(reservations.findById(reservation).orElseThrow().getStatus())
				.isEqualTo(Reservation.Status.EXPIRADA);
		assertThat(bicycles.findByFleetId("bike-ride").orElseThrow().getStatus())
				.isEqualTo(BicycleStatus.DISPONIVEL);
	}

	@RepeatedTest(3)
	void pickingUpWhileTheReservationExpiresLeavesTheBicycleFree() throws Exception {
		Instant longAgo = Instant.now().minus(Duration.ofMinutes(31));
		Long reservation = reservations.save(new Reservation(courier, bicycle, longAgo, new BigDecimal("0.07"))).getId();

		var results = race(this::pickUp, () -> {
			reservationService.expire(reservation);
			return "expirada";
		});

		// A reserva expira sempre. Se a expiração chegar primeiro, a bicicleta fica livre e pode ser levantada
		// diretamente (BR-EST03-03); nunca começa uma viagem presa à reserva expirada.
		assertThat(results).contains("expirada");
		assertThat(reservations.findById(reservation).orElseThrow().getStatus())
				.isEqualTo(Reservation.Status.EXPIRADA);
		assertThat(jdbc.queryForObject("select count(*) from usage_period where reservation_id is not null", Long.class))
				.isZero();
		if (results.stream().anyMatch(PickupRequestService.PickupConflict.class::isInstance)) {
			assertThat(usages.count()).isZero();
			assertThat(bicycles.findByFleetId("bike-ride").orElseThrow().getStatus())
					.isEqualTo(BicycleStatus.DISPONIVEL);
		} else {
			assertThat(usages.count()).isEqualTo(1);
			assertThat(bicycles.findByFleetId("bike-ride").orElseThrow().getStatus())
					.isEqualTo(BicycleStatus.EM_USO);
		}
	}

	/** Um levantamento com uma referência nova, como dois cliques que não partilham o pedido. */
	private Object pickUp() {
		return service.start(UUID.randomUUID(), courier.getId(), "bike-ride", null, null);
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
