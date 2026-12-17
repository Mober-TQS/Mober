package pt.ua.tqs.mober.pricing;

import java.math.BigDecimal;
import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Uma alteração das tarifas: quem a fez e quando (BR-ADM04-05). Nunca é alterada depois de inserida. */
@Entity
@Table(name = "pricing_change")
class PricingChange {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(nullable = false, precision = 10, scale = 2, updatable = false)
	private BigDecimal depositAmount;

	@Column(nullable = false, precision = 11, scale = 3, updatable = false)
	private BigDecimal pricePerKm;

	/** Id da conta, sem chave estrangeira: o histórico não depende de a conta continuar a existir. */
	@Column(nullable = false, updatable = false)
	private Long changedBy;

	@Column(nullable = false, updatable = false)
	private Instant changedAt;

	protected PricingChange() {
		// exigido pelo JPA
	}

	PricingChange(Pricing pricing, Long changedBy, Instant changedAt) {
		this.depositAmount = pricing.depositAmount();
		this.pricePerKm = pricing.pricePerKm();
		this.changedBy = changedBy;
		this.changedAt = changedAt;
	}

	Pricing pricing() {
		return new Pricing(depositAmount, pricePerKm);
	}

	Long getChangedBy() {
		return changedBy;
	}

	Instant getChangedAt() {
		return changedAt;
	}
}
