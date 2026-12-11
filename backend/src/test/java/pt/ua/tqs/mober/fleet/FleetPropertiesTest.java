package pt.ua.tqs.mober.fleet;

import java.math.BigDecimal;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.autoconfigure.context.ConfigurationPropertiesAutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.validation.autoconfigure.ValidationAutoConfiguration;
import org.springframework.context.annotation.Configuration;

import static org.assertj.core.api.Assertions.assertThat;

/** BR-INV-08: o mínimo de bateria é configurável, começa em 75 % e tem de ser uma percentagem. */
class FleetPropertiesTest {

	@Configuration(proxyBeanMethods = false)
	@EnableConfigurationProperties(FleetProperties.class)
	static class Config {
	}

	private final ApplicationContextRunner runner = new ApplicationContextRunner()
			.withConfiguration(AutoConfigurations.of(ConfigurationPropertiesAutoConfiguration.class,
					ValidationAutoConfiguration.class))
			.withUserConfiguration(Config.class);

	@Test
	void minimumBatteryDefaultsToSeventyFivePercent() {
		runner.run(context -> assertThat(context.getBean(FleetProperties.class).minBatteryPercent())
				.isEqualByComparingTo("75"));
	}

	@Test
	void minimumBatteryCanBeChanged() {
		runner.withPropertyValues("mober.fleet.min-battery-percent=80")
				.run(context -> assertThat(context.getBean(FleetProperties.class).minBatteryPercent())
						.isEqualTo(new BigDecimal("80")));
	}

	@ParameterizedTest
	@ValueSource(strings = { "-1", "100.01" })
	void minimumBatteryOutsideZeroToHundredIsRejected(String value) {
		runner.withPropertyValues("mober.fleet.min-battery-percent=" + value)
				.run(context -> assertThat(context).hasFailed());
	}
}
