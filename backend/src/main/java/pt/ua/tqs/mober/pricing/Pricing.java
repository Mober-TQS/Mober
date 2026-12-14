package pt.ua.tqs.mober.pricing;

import java.math.BigDecimal;

/**
 * Caução e preço por quilómetro. Só existe com valores válidos (BR-ADM04-01): superiores a 0, com até
 * 8 dígitos inteiros e sem casas a mais, mesmo que sejam zeros. Nada é arredondado.
 */
public record Pricing(BigDecimal depositAmount, BigDecimal pricePerKm) {

	private static final int MAX_INTEGER_DIGITS = 8;

	public Pricing {
		require(depositAmount, 2, "O valor da caução");
		require(pricePerKm, 3, "O preço por quilómetro");
	}

	private static void require(BigDecimal value, int maxDecimals, String name) {
		// Em long: o expoente de um número como 1E+2147483647 não pode dar a volta e passar
		if (value == null || value.signum() <= 0 || value.scale() > maxDecimals
				|| (long) value.precision() - value.scale() > MAX_INTEGER_DIGITS) {
			throw new IllegalArgumentException(name + " tem de ser superior a 0, com até " + MAX_INTEGER_DIGITS
					+ " dígitos inteiros e " + maxDecimals + " casas decimais.");
		}
	}
}
