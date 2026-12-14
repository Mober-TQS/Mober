package pt.ua.tqs.mober.pricing;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DataJpaTest
class PricingHistoryTest {

	private static final Instant NOW = Instant.parse("2026-12-14T10:00:00Z");

	@Autowired PricingChangeRepository changes;
	@Autowired EntityManager entityManager;
	@Value("${mober.pickup.deposit-amount}") BigDecimal initialDeposit;
	@Value("${mober.pricing.price-per-km}") BigDecimal initialPrice;

	/** Um serviço novo faz as vezes de um reinício da aplicação. */
	private PricingService service() {
		return new PricingService(changes, Clock.fixed(NOW, ZoneOffset.UTC), initialDeposit, initialPrice);
	}

	/** BR-ADM04-02: 10,00 € e 0,07 €/km até haver uma alteração. */
	@Test
	void theConfiguredValuesApplyUntilThereIsAChange() {
		Pricing current = service().current();
		assertThat(current.depositAmount()).isEqualByComparingTo("10.00");
		assertThat(current.pricePerKm()).isEqualByComparingTo("0.07");
	}

	@Test
	void theLastChangeAppliesEvenWithEqualTimesAndAfterARestart() {
		service().update(pricing("20.00", "0.10"), 1L);
		service().update(pricing("15.00", "0.001"), 2L);
		entityManager.flush();
		entityManager.clear();

		Pricing current = service().current();
		assertThat(current.depositAmount()).isEqualByComparingTo("15.00");
		assertThat(current.pricePerKm()).isEqualByComparingTo("0.001");
		assertThat(service().confirm(new BigDecimal("15"), new BigDecimal("0.001"))).isEqualTo(current);
		assertThatThrownBy(() -> service().confirm(new BigDecimal("20"), new BigDecimal("0.10")))
				.isInstanceOf(PriceChanged.class);
	}

	/** BR-ADM04-05: cada alteração guarda quem a fez e quando, sem substituir as anteriores. */
	@Test
	void everyChangeIsKeptWithItsAuthorAndTime() {
		service().update(pricing("20.00", "0.10"), 7L);
		service().update(pricing("15.00", "0.095"), 8L);
		entityManager.flush();
		entityManager.clear();

		var history = entityManager
				.createQuery("select c from PricingChange c order by c.id", PricingChange.class)
				.getResultList();
		assertThat(history).extracting(PricingChange::getChangedBy).containsExactly(7L, 8L);
		assertThat(history).extracting(PricingChange::getChangedAt).containsExactly(NOW, NOW);
		assertThat(history).extracting(c -> c.pricing().pricePerKm().toPlainString())
				.containsExactly("0.100", "0.095");
	}

	private static Pricing pricing(String deposit, String price) {
		return new Pricing(new BigDecimal(deposit), new BigDecimal(price));
	}
}
