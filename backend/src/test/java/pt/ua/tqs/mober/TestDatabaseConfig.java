package pt.ua.tqs.mober;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** PostgreSQL real e descartável para os testes que arrancam a aplicação (requer Docker). */
@TestConfiguration(proxyBeanMethods = false)
public class TestDatabaseConfig {

	@Bean
	@ServiceConnection
	PostgreSQLContainer database() {
		return new PostgreSQLContainer("postgres:17-alpine");
	}
}
