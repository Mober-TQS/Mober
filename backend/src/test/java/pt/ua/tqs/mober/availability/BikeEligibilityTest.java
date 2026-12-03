package pt.ua.tqs.mober.availability;

import java.math.BigDecimal;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BikeEligibilityTest {
	private static final BigDecimal MINIMUM = BikeEligibility.DEFAULT_MINIMUM_BATTERY;

	private boolean eligible(boolean available, boolean activeHub, boolean faultBlocked, String battery) {
		return BikeEligibility.isEligible(available, activeHub, faultBlocked,
				battery == null ? null : new BigDecimal(battery), MINIMUM);
	}

	@Test
	void batteryThresholdIsInclusiveAndUnknownBatteryIsNotEligible() {
		assertFalse(eligible(true, true, false, "74"));
		assertTrue(eligible(true, true, false, "75"));
		assertTrue(eligible(true, true, false, "76"));
		assertFalse(eligible(true, true, false, null));
	}

	@Test
	void eachOperationalConditionIsRequired() {
		assertFalse(eligible(false, true, false, "100"));
		assertFalse(eligible(true, false, false, "100"));
		assertFalse(eligible(true, true, true, "100"));
	}

	@Test
	void batteryAndConfiguredMinimumMustBeValidPercentages() {
		assertFalse(eligible(true, true, false, "101"));
		assertFalse(eligible(true, true, false, "-1"));
		assertThrows(IllegalArgumentException.class,
				() -> BikeEligibility.isEligible(true, true, false, BigDecimal.TEN, new BigDecimal("101")));
		assertThrows(IllegalArgumentException.class,
				() -> BikeEligibility.isEligible(true, true, false, BigDecimal.TEN, new BigDecimal("-1")));
	}

	@Test
	void minimumCanBeConfigured() {
		assertTrue(BikeEligibility.isEligible(true, true, false, new BigDecimal("60"), new BigDecimal("60")));
		assertFalse(BikeEligibility.isEligible(true, true, false, new BigDecimal("59.9"), new BigDecimal("60")));
	}
}
