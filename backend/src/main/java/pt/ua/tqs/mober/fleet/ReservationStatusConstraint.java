package pt.ua.tqs.mober.fleet;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.stream.Collectors;

import jakarta.persistence.EntityManagerFactory;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Mantém a restrição {@code CHECK} dos estados da reserva igual ao enum {@link Reservation.Status}.
 * O Hibernate cria-a com a tabela, mas {@code ddl-auto=update} não a altera quando aparece um estado novo: numa base
 * já existente, gravar um levantamento falharia.
 */
@Component
class ReservationStatusConstraint implements InitializingBean {

	private final JdbcTemplate jdbc;

	/** Depender do {@link EntityManagerFactory} garante que o Hibernate já criou ou atualizou o esquema. */
	ReservationStatusConstraint(JdbcTemplate jdbc, EntityManagerFactory schemaIsReady) {
		this.jdbc = jdbc;
	}

	/** No arranque, antes de a aplicação aceitar pedidos. */
	@Override
	public void afterPropertiesSet() {
		update();
	}

	/** Pode correr várias vezes. Só em PostgreSQL: os testes em H2 criam sempre o esquema de novo. */
	void update() {
		String database = jdbc.execute((ConnectionCallback<String>) ReservationStatusConstraint::productName);
		if (!"PostgreSQL".equals(database)) {
			return;
		}
		String statuses = Arrays.stream(Reservation.Status.values())
				.map(status -> "'" + status.name() + "'")
				.collect(Collectors.joining(", "));
		// Um só comando: a tabela nunca fica sem restrição
		jdbc.execute("alter table reservation drop constraint if exists reservation_status_check, "
				+ "add constraint reservation_status_check check (status in (" + statuses + "))");
	}

	private static String productName(Connection connection) throws SQLException {
		return connection.getMetaData().getDatabaseProductName();
	}
}
