package pt.ua.tqs.mober.fleet;

import java.sql.Connection;
import java.sql.SQLException;

import org.springframework.beans.factory.InitializingBean;
import org.springframework.context.annotation.DependsOn;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Mantém a restrição {@code CHECK} dos estados da reserva igual ao enum {@link Reservation.Status}.
 * O Hibernate cria-a com a tabela, mas {@code ddl-auto=update} não a altera quando aparece um estado novo: numa base
 * já existente, gravar um levantamento falharia.
 *
 * <p>Depender do {@code entityManagerFactory} garante que o Hibernate já criou ou atualizou o esquema.
 */
@Component
@DependsOn("entityManagerFactory")
class ReservationStatusConstraint implements InitializingBean {

	/**
	 * Um só comando: a tabela nunca fica sem restrição. A lista tem de ter todos os estados do enum; um teste
	 * confirma-o.
	 */
	private static final String RECREATE_CONSTRAINT = "alter table reservation "
			+ "drop constraint if exists reservation_status_check, "
			+ "add constraint reservation_status_check check (status in ('ATIVA', 'LEVANTADA', 'EXPIRADA', 'CANCELADA'))";

	private final JdbcTemplate jdbc;

	ReservationStatusConstraint(JdbcTemplate jdbc) {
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
		if ("PostgreSQL".equals(database)) {
			jdbc.execute(RECREATE_CONSTRAINT);
		}
	}

	private static String productName(Connection connection) throws SQLException {
		return connection.getMetaData().getDatabaseProductName();
	}
}
