package pt.ua.tqs.mober.pricing;

import java.util.Locale;

/**
 * Os valores aceites pelo estafeta já não são os atuais (BR-ADM04-06). Não herda de
 * {@link IllegalStateException}: o levantamento apanha essas e o código {@code PRICE_CHANGED} perdia-se.
 */
public class PriceChanged extends RuntimeException {

	private final transient Pricing current;

	PriceChanged(Pricing current) {
		super(String.format(Locale.forLanguageTag("pt-PT"),
				"A caução ou o preço mudaram. Valores atuais: caução %.2f € e %.3f €/km.",
				current.depositAmount(), current.pricePerKm()));
		this.current = current;
	}

	public Pricing current() {
		return current;
	}
}
