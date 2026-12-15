package pt.ua.tqs.mober.telemetry;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import pt.ua.tqs.mober.fleet.Bicycle;
import pt.ua.tqs.mober.fleet.TelemetryReading;

/**
 * Lê uma mensagem de telemetria do contrato do simulador ({@code simulator/contract/schemas/telemetry.schema.json},
 * versão 1.x). Só tira o que a frota usa; campos novos de versões menores seguintes são ignorados.
 */
class TelemetryMessageParser {

	private static final BigDecimal MAX_BATTERY = BigDecimal.valueOf(100);
	/** Versão semântica com o número principal 1, como o contrato a escreve (por exemplo {@code 1.0.0}). */
	private static final Pattern SUPPORTED_VERSION = Pattern.compile("1\\.\\d+\\.\\d+");
	/** Tópico MQTT esperado ({@code fleet/<fleetId>/vehicles/<vehicleId>/telemetry}) sem usar {@code $} para rejeitar {@code \n} final. */
	private static final Pattern TOPIC_PATTERN = Pattern
			.compile("fleet/([A-Za-z0-9_-]{1,64})/vehicles/([A-Za-z0-9_-]{1,64})/telemetry");

	/** Formatos do contrato para identificadores e códigos de avaria ({@code envelope.schema.json}). */
	private static final Pattern IDENTIFIER = Pattern.compile("[A-Za-z0-9_-]{1,64}");
	private static final Pattern CODE = Pattern.compile("[A-Z][A-Z0-9_]*");

	private final JsonMapper json;

	TelemetryMessageParser(JsonMapper json) {
		this.json = json;
	}

	/** Vazio se o tópico ou a mensagem não forem telemetria válida: uma mensagem má nunca deve parar a subscrição. */
	Optional<TelemetryReading> parse(String topic, String payload) {
		if (topic == null || payload == null) {
			return Optional.empty();
		}
		Matcher topicMatcher = TOPIC_PATTERN.matcher(topic);
		if (!topicMatcher.matches()) {
			return Optional.empty();
		}
		String topicFleetId = topicMatcher.group(1);
		String topicVehicleId = topicMatcher.group(2);
		try {
			JsonNode message = json.readTree(payload);
			if (!SUPPORTED_VERSION.matcher(message.path("schemaVersion").asString("")).matches()
					|| !"telemetry".equals(message.path("type").asString(""))) {
				return Optional.empty();
			}
			JsonNode messageIdNode = message.path("messageId");
			if (!messageIdNode.isString()) {
				return Optional.empty();
			}
			String messageId = messageIdNode.asString("");
			if (messageId.isBlank()) {
				return Optional.empty();
			}
			JsonNode fleetIdNode = message.path("fleetId");
			JsonNode vehicleIdNode = message.path("vehicleId");
			if (!fleetIdNode.isString() || !vehicleIdNode.isString()) {
				return Optional.empty();
			}
			String fleetId = fleetIdNode.asString("");
			String vehicleId = vehicleIdNode.asString("");
			if (!topicFleetId.equals(fleetId) || !topicVehicleId.equals(vehicleId)) {
				return Optional.empty();
			}
			JsonNode data = message.path("data");
			JsonNode battery = data.path("batteryPercent");
			if (!battery.isNumber()) {
				return Optional.empty();
			}
			BigDecimal percent = battery.decimalValue();
			if (percent.signum() < 0 || percent.compareTo(MAX_BATTERY) > 0) {
				return Optional.empty();
			}
			Instant timestamp = Instant.parse(message.path("timestamp").asString(""));
			UUID parsedMessageId = UUID.fromString(messageId);
			if (!parsedMessageId.toString().equalsIgnoreCase(messageId)) {
				return Optional.empty();
			}
			Double lat = null;
			Double lon = null;
			JsonNode position = data.path("position");
			if (position.isObject()) {
				JsonNode latNode = position.path("lat");
				JsonNode lonNode = position.path("lon");
				if (latNode.isNumber() && lonNode.isNumber()) {
					double parsedLat = latNode.doubleValue();
					double parsedLon = lonNode.doubleValue();
					if (Double.isFinite(parsedLat) && Double.isFinite(parsedLon)
							&& parsedLat >= -90.0 && parsedLat <= 90.0
							&& parsedLon >= -180.0 && parsedLon <= 180.0) {
						lat = parsedLat;
						lon = parsedLon;
					}
				}
			}
			Bicycle.LockState lockState = parseLockState(data);
			JsonNode charging = data.path("chargingEnabled");
			return Optional.of(new TelemetryReading(vehicleId, percent, timestamp, parsedMessageId, lat, lon,
					lockState, textMatching(data.path("hubId"), IDENTIFIER),
					charging.isBoolean() ? charging.booleanValue() : null,
					textMatching(data.path("faultCode"), CODE)));
		} catch (JacksonException | DateTimeParseException | IllegalArgumentException e) {
			return Optional.empty();
		}
	}

	/** O texto do campo, ou {@code null} se não for texto ou não tiver o formato do contrato. */
	private static String textMatching(JsonNode node, Pattern format) {
		return node.isString() && format.matcher(node.asString("")).matches() ? node.asString("") : null;
	}

	private static Bicycle.LockState parseLockState(JsonNode data) {
		JsonNode node = data.path("lockState");
		if (!node.isString()) {
			return null;
		}
		return switch (node.asString("")) {
			case "locked" -> Bicycle.LockState.LOCKED;
			case "unlocked" -> Bicycle.LockState.UNLOCKED;
			default -> null;
		};
	}
}
