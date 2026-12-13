package pt.ua.tqs.mober.fleet;

import java.math.BigDecimal;

enum BatteryAlert {
	NORMAL, LOW, CRITICAL;

	private static final BigDecimal CRITICAL_LIMIT = BigDecimal.valueOf(5);
	private static final BigDecimal LOW_LIMIT = BigDecimal.valueOf(15);

	static BatteryAlert classify(BigDecimal percent) {
		if (percent == null) return null;
		if (percent.compareTo(CRITICAL_LIMIT) <= 0) return CRITICAL;
		return percent.compareTo(LOW_LIMIT) <= 0 ? LOW : NORMAL;
	}
}
