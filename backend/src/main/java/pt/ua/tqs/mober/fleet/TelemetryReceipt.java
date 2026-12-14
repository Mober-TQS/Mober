package pt.ua.tqs.mober.fleet;

import java.util.UUID;

import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

/** A chave composta identifica uma entrega aceite, mesmo após um reinício. */
@Entity
@Table(name = "telemetry_receipt")
class TelemetryReceipt {
	@Embeddable
	record Key(Long bicycleId, UUID messageId) {}

	@EmbeddedId
	private Key key;

	protected TelemetryReceipt() {}

	TelemetryReceipt(Key key) {
		this.key = key;
	}
}
