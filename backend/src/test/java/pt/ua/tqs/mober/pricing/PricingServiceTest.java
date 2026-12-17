package pt.ua.tqs.mober.pricing;

import java.math.BigDecimal;
import java.time.Clock;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PricingServiceTest {

	private final PricingChangeRepository changes = mock(PricingChangeRepository.class);
	private PricingService service;

	@BeforeEach
	void setup() {
		when(changes.findFirstByOrderByIdDesc()).thenReturn(Optional.empty());
		service = new PricingService(changes, Clock.systemUTC(), new BigDecimal("10.00"), new BigDecimal("0.070"));
	}

	/** A comparação é por valor: o mapa envia {@code 0.07} quando o servidor tem {@code 0.070}. */
	@ParameterizedTest
	@CsvSource({ "10, 0.07", "10.00, 0.070", "10.000, 0.0700" })
	void confirmsEqualValuesWithOtherScalesAndReturnsTheServerOnes(BigDecimal deposit, BigDecimal price) {
		Pricing confirmed = service.confirm(deposit, price);
		assertThat(confirmed.depositAmount()).isEqualTo(new BigDecimal("10.00"));
		assertThat(confirmed.pricePerKm()).isEqualTo(new BigDecimal("0.070"));
	}

	@ParameterizedTest
	@CsvSource({ "10.00, 0.08", "12.50, 0.070", ", 0.08", "12.50, ", "12.50, 0.08" })
	void refusesWhenAnySentValueDiffers(BigDecimal deposit, BigDecimal price) {
		assertThatThrownBy(() -> service.confirm(deposit, price))
				.isInstanceOf(PriceChanged.class)
				.isNotInstanceOf(IllegalStateException.class)
				.isNotInstanceOf(IllegalArgumentException.class)
				.hasMessageContaining("10,00 €")
				.hasMessageContaining("0,070 €/km")
				.extracting(e -> ((PriceChanged) e).current())
				.isEqualTo(new Pricing(new BigDecimal("10.00"), new BigDecimal("0.070")));
	}

	/** Quem não envia um valor não o confirma (testes de BDD e de carga anteriores). */
	@ParameterizedTest
	@CsvSource({ ", ", "10, ", ", 0.07" })
	void doesNotCheckTheValuesThatWereNotSent(BigDecimal deposit, BigDecimal price) {
		assertThat(service.confirm(deposit, price))
				.isEqualTo(new Pricing(new BigDecimal("10.00"), new BigDecimal("0.070")));
	}

	@ParameterizedTest
	@CsvSource({ "1.000, 0.07", "0, 0.07", "10.00, 0", "10.00, 0.0001" })
	void anInvalidInitialConfigurationStopsTheApplication(String deposit, String price) {
		new ApplicationContextRunner()
				.withBean(PricingChangeRepository.class, () -> changes)
				.withBean(Clock.class, Clock::systemUTC)
				.withBean(PricingService.class)
				.withPropertyValues("mober.pickup.deposit-amount=" + deposit, "mober.pricing.price-per-km=" + price)
				.run(context -> assertThat(context).hasFailed()
						.getFailure().rootCause().isInstanceOf(IllegalArgumentException.class));
	}

	@Test
	void aValidInitialConfigurationStarts() {
		new ApplicationContextRunner()
				.withBean(PricingChangeRepository.class, () -> changes)
				.withBean(Clock.class, Clock::systemUTC)
				.withBean(PricingService.class)
				.withPropertyValues("mober.pickup.deposit-amount=10.00", "mober.pricing.price-per-km=0.07")
				.run(context -> assertThat(context).hasNotFailed());
	}
}
