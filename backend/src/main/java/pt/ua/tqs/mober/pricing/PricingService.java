package pt.ua.tqs.mober.pricing;

import java.math.BigDecimal;
import java.time.Clock;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/** Único sítio de onde se obtêm a caução e o preço em vigor (BR-ADM04-02). */
@Service
public class PricingService {

	private final PricingChangeRepository changes;
	private final Clock clock;
	private final Pricing initial;

	PricingService(PricingChangeRepository changes, Clock clock,
			@Value("${mober.pickup.deposit-amount}") BigDecimal initialDepositAmount,
			@Value("${mober.pricing.price-per-km}") BigDecimal initialPricePerKm) {
		this.changes = changes;
		this.clock = clock;
		// Construído já aqui para uma configuração inválida impedir o arranque
		this.initial = new Pricing(initialDepositAmount, initialPricePerKm);
	}

	/** Os dois valores, lidos juntos: a última alteração ou, se não houver, os iniciais. */
	public Pricing current() {
		return changes.findFirstByOrderByIdDesc().map(PricingChange::pricing).orElse(initial);
	}

	public Pricing update(Pricing pricing, Long changedBy) {
		return changes.save(new PricingChange(pricing, changedBy, clock.instant())).pricing();
	}

	/**
	 * Lê os valores em vigor, compara-os com os que o estafeta viu e devolve-os: quem chama deve guardar os
	 * devolvidos, na mesma transação. Um valor não enviado ({@code null}) não é confirmado.
	 *
	 * @throws PriceChanged se algum valor enviado for diferente
	 */
	public Pricing confirm(BigDecimal expectedDepositAmount, BigDecimal expectedPricePerKm) {
		Pricing current = current();
		if (differs(expectedDepositAmount, current.depositAmount())
				|| differs(expectedPricePerKm, current.pricePerKm())) {
			throw new PriceChanged(current);
		}
		return current;
	}

	/** Compara por valor: {@code 0.07} e {@code 0.070} são o mesmo preço. */
	private static boolean differs(BigDecimal expected, BigDecimal actual) {
		return expected != null && expected.compareTo(actual) != 0;
	}
}
