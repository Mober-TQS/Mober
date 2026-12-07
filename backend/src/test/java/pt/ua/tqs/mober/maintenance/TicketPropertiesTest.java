package pt.ua.tqs.mober.maintenance;

import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

import static org.assertj.core.api.Assertions.assertThat;

/** BR-MAN-05: os prazos são configuráveis e têm de fazer sentido. */
class TicketPropertiesTest {

	@Configuration(proxyBeanMethods = false)
	@EnableConfigurationProperties(TicketProperties.class)
	static class Config {
	}

	private final ApplicationContextRunner runner = new ApplicationContextRunner().withUserConfiguration(Config.class);

	@Test
	void defaultsToTwentyFourHoursWithARiskWindowOfFour() {
		runner.run(context -> assertThat(context.getBean(TicketProperties.class))
				.isEqualTo(new TicketProperties(Duration.ofHours(24), Duration.ofHours(4))));
	}

	@ParameterizedTest
	@CsvSource({ "48h, 8h, true", "24h, 0h, true", "0h, 0h, false", "24h, -1h, false", "4h, 4h, false" })
	void onlyAcceptsAPositiveSlaLongerThanTheRiskWindow(String sla, String risk, boolean accepted) {
		runner.withPropertyValues("mober.tickets.sla=" + sla, "mober.tickets.risk-window=" + risk)
				.run(context -> assertThat(context.getStartupFailure() == null).isEqualTo(accepted));
	}
}
