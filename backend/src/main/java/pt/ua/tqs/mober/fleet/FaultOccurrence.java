package pt.ua.tqs.mober.fleet;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;

@Entity
@Table(indexes = { @Index(columnList = "bicycleId, pending"), @Index(columnList = "bicycleId, faultId") })
class FaultOccurrence {
	@Id @GeneratedValue
	private Long id;
	private Long bicycleId;
	private UUID faultId;
	private Instant observedAt;
	private String code;
	private boolean critical;
	private boolean pending;
	// Ticket já registado, mas a avaria chegou atrasada durante este período de uso.
	private Long awaitingPeriodId;

	protected FaultOccurrence() {}

	FaultOccurrence(Long bicycleId, VehicleFault fault) {
		this.bicycleId = bicycleId;
		faultId = fault.faultId();
		observedAt = fault.timestamp();
		code = fault.code();
		critical = fault.critical();
		pending = true;
	}

	VehicleFault reading(String fleetId) {
		return new VehicleFault(fleetId, code, critical, observedAt, faultId);
	}

	void awaitConfirmation(Long periodId) {
		awaitingPeriodId = periodId;
	}

	boolean awaitsConfirmationOf(VehicleFault fault) {
		return awaitingPeriodId != null && critical && fault.critical() && code.equals(fault.code());
	}

	boolean matches(UsagePeriod period) {
		return period.getId().equals(awaitingPeriodId);
	}

	void clearConfirmation() {
		awaitingPeriodId = null;
	}

	void processed() {
		pending = false;
	}
}
