package pt.ua.tqs.mober.fleet;

import java.math.BigDecimal;
import java.time.Instant;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

import pt.ua.tqs.mober.TestDatabaseConfig;
import pt.ua.tqs.mober.user.Role;
import pt.ua.tqs.mober.user.User;
import pt.ua.tqs.mober.user.UserRepository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Uma base de dados criada antes da SCRUM-117 tem de passar a aceitar reservas LEVANTADA (BR-EST08-02). */
@SpringBootTest
@Import(TestDatabaseConfig.class)
class ReservationStatusConstraintIT {

	@Autowired
	ReservationStatusConstraint constraint;

	@Autowired
	JdbcTemplate jdbc;

	@Autowired
	ReservationRepository reservations;

	@Autowired
	BicycleRepository bicycles;

	@Autowired
	HubRepository hubs;

	@Autowired
	UserRepository users;

	private Long reservationId;

	@BeforeEach
	void createAReservation() {
		clean();
		User courier = users.save(new User("Estafeta", "constraint@example.org", "hash", Role.COURIER));
		Hub hub = hubs.save(new Hub("hub-constraint", "Restrição", new BigDecimal("40.6"), new BigDecimal("-8.6"), 2));
		Bicycle bicycle = bicycles.save(new Bicycle("bike-constraint", hub));
		reservationId = reservations.save(new Reservation(courier, bicycle, Instant.now(), new BigDecimal("0.07"))).getId();
	}

	@AfterEach
	void clean() {
		jdbc.update("delete from maintenance_ticket");
		jdbc.update("delete from fault_report");
		jdbc.update("delete from pickup_command");
		jdbc.update("delete from pickup_attempt");
		jdbc.update("delete from payment");
		jdbc.update("delete from telemetry_receipt");
		jdbc.update("delete from usage_period");
		jdbc.update("delete from usage");
		reservations.deleteAll();
		jdbc.update("delete from deposit_authorization");
		bicycles.deleteAll();
		hubs.deleteAll();
		users.deleteAll();
	}

	@Test
	void anOldDatabaseStartsAcceptingPickedUpReservations() {
		restoreTheConstraintFromBeforePickups();
		assertThatThrownBy(() -> setStatus("LEVANTADA")).isInstanceOf(DataIntegrityViolationException.class);

		constraint.update();

		setStatus("LEVANTADA");
		assertThat(reservations.findById(reservationId).orElseThrow().getStatus())
				.isEqualTo(Reservation.Status.LEVANTADA);
	}

	/** Falha se aparecer um estado novo no enum sem a restrição o incluir. */
	@ParameterizedTest
	@EnumSource(Reservation.Status.class)
	void everyStatusOfTheEnumIsAccepted(Reservation.Status status) {
		constraint.update();

		setStatus(status.name());

		assertThat(reservations.findById(reservationId).orElseThrow().getStatus()).isEqualTo(status);
	}

	@Test
	void anUnknownStatusIsStillRejected() {
		constraint.update();

		assertThatThrownBy(() -> setStatus("PERDIDA")).isInstanceOf(DataIntegrityViolationException.class);
	}

	@Test
	void itCanRunOnEveryStart() {
		constraint.update();
		constraint.update();

		setStatus("EXPIRADA");
		assertThat(reservations.findById(reservationId).orElseThrow().getStatus())
				.isEqualTo(Reservation.Status.EXPIRADA);
	}

	private void restoreTheConstraintFromBeforePickups() {
		jdbc.execute("alter table reservation drop constraint if exists reservation_status_check, "
				+ "add constraint reservation_status_check check (status in ('ATIVA', 'EXPIRADA'))");
	}

	private void setStatus(String status) {
		jdbc.update("update reservation set status = ? where id = ?", status, reservationId);
	}
}
