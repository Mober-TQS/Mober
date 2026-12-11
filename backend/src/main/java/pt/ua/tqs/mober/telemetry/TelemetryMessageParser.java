package pt.ua.tqs.mober.telemetry;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Optional;
import java.util.regex.Pattern;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import pt.ua.tqs.mober.fleet.TelemetryReading;

/**
 * Lê uma mensagem de telemetria do contrato do simulador ({@code simulator/contract/schemas/telemetry.schema.json},
 * versão 1.x). Só tira o que a frota usa; campos novos de versões menores seguintes são ignorados.
 */
class TelemetryMessageParser {

	private static final BigDecimal MAX_BATTERY = BigDecimal.valueOf(100);
	/** Versão semântica com o número principal 1, como o contrato a escreve (por exemplo {@code 1.0.0}). */
	private static final Pattern SUPPORTED_VERSION = Pattern.compile("1\\.\\d+\\.\\d+");

	private final JsonMapper json;

	TelemetryMessageParser(JsonMapper json) {
		this.json = json;
	}

	/** Vazio se a mensagem não for telemetria válida: uma mensagem má nunca deve parar a subscrição. */
	Optional<TelemetryReading> parse(String payload) {
		try {
			JsonNode message = json.readTree(payload);
			if (!SUPPORTED_VERSION.matcher(message.path("schemaVersion").asString("")).matches()
					|| !"telemetry".equals(message.path("type").asString(""))) {
				return Optional.empty();
			}
			String vehicleId = message.path("vehicleId").asString("");
			JsonNode battery = message.path("data").path("batteryPercent");
			if (vehicleId.isBlank() || !battery.isNumber()) {
				return Optional.empty();
			}
			BigDecimal percent = battery.decimalValue();
			if (percent.signum() < 0 || percent.compareTo(MAX_BATTERY) > 0) {
				return Optional.empty();
			}
			Instant timestamp = Instant.parse(message.path("timestamp").asString(""));
			return Optional.of(new TelemetryReading(vehicleId, percent, timestamp));
		} catch (JacksonException | DateTimeParseException e) {
			return Optional.empty();
		}
	}
}
