package pt.ua.tqs.mober.fleet;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.EnumSet;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvFileSource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Combinatorial 2-wise (PICT) tests for {@link Bicycle#isEligibleForBooking(BigDecimal)}.
 */
class BicycleBookingEligibilityPairwiseTest {

	private static final BigDecimal MIN_BATTERY = new BigDecimal("75");
	private static final Set<BatteryLevel> ELIGIBLE_BATTERY_LEVELS = EnumSet.noneOf(BatteryLevel.class);
	private static int ineligibleCount;

	enum PendingPickup {
		NONE, HELD
	}

	enum HubState {
		ACTIVE, INACTIVE, NONE
	}

	enum ReportedFault {
		NONE, PRESENT
	}

	enum BatteryLevel {
		UNKNOWN, BELOW_MIN, AT_MIN, ABOVE_MIN
	}

	@BeforeAll
	static void resetCounters() {
		ELIGIBLE_BATTERY_LEVELS.clear();
		ineligibleCount = 0;
	}

	@AfterAll
	static void verifyEligibleAndIneligibleCoverage() {
		assertThat(ELIGIBLE_BATTERY_LEVELS).containsExactlyInAnyOrder(BatteryLevel.AT_MIN, BatteryLevel.ABOVE_MIN);
		assertThat(ineligibleCount).isPositive();
	}

	@ParameterizedTest(name = "[{index}] status={0}, pickup={1}, hub={2}, parking={3}, faultBlk={4}, fault={5}, bat={6} -> {7}")
	@CsvFileSource(resources = "/pairwise/bicycle_booking_eligibility.csv", numLinesToSkip = 1)
	void isEligibleForBookingMatchesPairwiseModel(BicycleStatus status, PendingPickup pendingPickup, HubState hubState,
			boolean parkingPending, boolean faultBlocked, ReportedFault reportedFault, BatteryLevel batteryLevel,
			boolean expectedEligible) {

		if (expectedEligible) {
			ELIGIBLE_BATTERY_LEVELS.add(batteryLevel);
		} else {
			ineligibleCount++;
		}

		Hub hub = new Hub("hub-forum", "Forum Aveiro", new BigDecimal("40.6412"), new BigDecimal("-8.6501"), 5);
		Bicycle bicycle = new Bicycle("mober-bike-0001", hub);

		// returnToHub(hub) sets parkingPending=true along with hub and DISPONIVEL; applying hubState and status
		// afterwards preserves parkingPending=true while letting those dimensions vary independently.
		if (parkingPending) {
			bicycle.returnToHub(hub);
		}
		switch (hubState) {
			case ACTIVE -> bicycle.setCurrentHub(hub);
			case INACTIVE -> {
				hub.deactivate();
				bicycle.setCurrentHub(hub);
			}
			case NONE -> bicycle.setCurrentHub(null);
		}
		bicycle.setStatus(status);
		if (pendingPickup == PendingPickup.HELD) {
			bicycle.holdForPickup("pickup-1");
		}
		bicycle.setFaultBlocked(faultBlocked);
		if (reportedFault == ReportedFault.PRESENT) {
			bicycle.registerFault("BRAKE_FAULT", Instant.parse("2026-12-07T10:00:00Z"),
					UUID.fromString("00000000-0000-0000-0000-000000000001"));
		}
		switch (batteryLevel) {
			case UNKNOWN -> {
				// batteryPercent stays null
			}
			case BELOW_MIN -> bicycle.setBatteryPercent(new BigDecimal("74.99"));
			case AT_MIN -> bicycle.setBatteryPercent(new BigDecimal("75.00"));
			case ABOVE_MIN -> bicycle.setBatteryPercent(new BigDecimal("100.00"));
		}

		assertThat(bicycle.isEligibleForBooking(MIN_BATTERY)).isEqualTo(expectedEligible);
	}
}
