package pt.ua.tqs.mober.fleet;

import java.time.Duration;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

class UsagePropertiesTest {

	/** O modelo exige um prazo de devolução posterior ao início. */
	@ParameterizedTest
	@ValueSource(strings = { "PT0S", "PT-1H" })
	void theTimeToReturnHasToBePositive(Duration maxDuration) {
		assertThatThrownBy(() -> new UsageProperties(maxDuration))
				.isInstanceOf(IllegalArgumentException.class)
				.hasMessageContaining("mober.usage.max-duration");
	}
}
