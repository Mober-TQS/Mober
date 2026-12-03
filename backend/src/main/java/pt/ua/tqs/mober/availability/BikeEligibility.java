package pt.ua.tqs.mober.availability;

import java.math.BigDecimal;
import java.util.Objects;

/** Regra de atribuição, independente da representação persistida da bicicleta. */
public final class BikeEligibility {

	public static final BigDecimal DEFAULT_MINIMUM_BATTERY = new BigDecimal("75");
	private static final BigDecimal MAX_BATTERY = new BigDecimal("100");

	private BikeEligibility() {
	}

	/** Um hub ausente deve ser representado por activeHub=false. */
	public static boolean isEligible(boolean available, boolean activeHub, boolean faultBlocked,
			BigDecimal battery, BigDecimal minimumBattery) {
		Objects.requireNonNull(minimumBattery, "minimumBattery");
		if (minimumBattery.signum() < 0 || minimumBattery.compareTo(MAX_BATTERY) > 0) {
			throw new IllegalArgumentException("Minimum battery must be between 0 and 100");
		}
		return available && activeHub && !faultBlocked && battery != null
				&& battery.signum() >= 0 && battery.compareTo(MAX_BATTERY) <= 0
				&& battery.compareTo(minimumBattery) >= 0;
	}
}
