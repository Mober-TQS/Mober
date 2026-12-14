package pt.ua.tqs.mober.pricing;

import java.math.BigDecimal;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Fronteiras de cada campo (BR-ADM04-01). */
class PricingTest {

	private static final BigDecimal DEPOSIT = new BigDecimal("10.00");
	private static final BigDecimal PRICE = new BigDecimal("0.07");

	@ParameterizedTest
	@ValueSource(strings = { "0.01", "1", "12.50", "99999999", "99999999.99", "1E+7" })
	void acceptsDepositsWithinTheLimits(BigDecimal deposit) {
		assertThatCode(() -> new Pricing(deposit, PRICE)).doesNotThrowAnyException();
	}

	/** Casas a mais são recusadas mesmo que sejam zeros: {@code 1.000} tanto pode ser mil como um. */
	@ParameterizedTest
	@NullSource
	@ValueSource(strings = { "0", "0.00", "-0.01", "0.001", "1.000", "12.500", "10.005", "100000000", "1E+8",
			"1E+2147483647" })
	void rejectsInvalidDeposits(BigDecimal deposit) {
		assertThatThrownBy(() -> new Pricing(deposit, PRICE))
				.isInstanceOf(IllegalArgumentException.class)
				.hasMessageContaining("caução");
	}

	@ParameterizedTest
	@ValueSource(strings = { "0.001", "0.07", "0.095", "99999999", "99999999.999" })
	void acceptsPricesWithinTheLimits(BigDecimal price) {
		assertThatCode(() -> new Pricing(DEPOSIT, price)).doesNotThrowAnyException();
	}

	@ParameterizedTest
	@NullSource
	@ValueSource(strings = { "0", "0.000", "-0.001", "0.0001", "0.0950", "1.0000", "100000000", "1E+8",
			"1E+2147483647" })
	void rejectsInvalidPrices(BigDecimal price) {
		assertThatThrownBy(() -> new Pricing(DEPOSIT, price))
				.isInstanceOf(IllegalArgumentException.class)
				.hasMessageContaining("preço");
	}

	@Test
	void keepsTheValuesWithoutRounding() {
		var pricing = new Pricing(new BigDecimal("12.50"), new BigDecimal("0.095"));
		assertThat(pricing.depositAmount()).isEqualTo(new BigDecimal("12.50"));
		assertThat(pricing.pricePerKm()).isEqualTo(new BigDecimal("0.095"));
	}
}
