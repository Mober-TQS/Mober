package pt.ua.tqs.mober.fleet;

import java.time.Clock;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Relógio injetado no {@link FleetService}, para as horas registadas poderem ser fixadas nos testes. */
@Configuration
class FleetConfig {

	@Bean
	Clock clock() {
		return Clock.systemUTC();
	}
}
