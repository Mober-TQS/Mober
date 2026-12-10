package pt.ua.tqs.mober.fleet;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Regras das utilizações ({@code mober.usage.*}).
 *
 * @param maxDuration tempo para devolver, contado desde o primeiro levantamento
 */
@ConfigurationProperties("mober.usage")
public record UsageProperties(@DefaultValue("10h") Duration maxDuration) {

	public UsageProperties {
		if (!maxDuration.isPositive()) {
			throw new IllegalArgumentException("mober.usage.max-duration tem de ser positivo");
		}
	}
}
