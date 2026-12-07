package pt.ua.tqs.mober;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

/** Arranca a aplicação inteira com PostgreSQL (Testcontainers): precisa de Docker, por isso é um *IT. */
@SpringBootTest
@Import(TestDatabaseConfig.class)
class MoberBackendApplicationIT {

	@Test
	void contextLoads() {
	}

}
