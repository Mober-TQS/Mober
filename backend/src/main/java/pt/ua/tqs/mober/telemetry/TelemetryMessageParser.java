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
import pt.ua.tqs.mober.fleet.VehicleFault;

/**
 * Lê as mensagens de telemetria e de eventos do contrato do simulador ({@code simulator/contract/schemas}, versão 1.x). Só tira o que a frota usa; campos novos de versões menores seguintes são ignorados.
 */
class TelemetryMessageParser {

	private static final BigDecimal MAX_BATTERY = BigDecimal.valueOf(100);
	/** Versão semântica com o número principal 1, como o contrato a escreve (por exemplo {@code 1.0.0}). */
	private static final Pattern SUPPORTED_VERSION = Pattern.compile("1\\.\\d+\\.\\d+");
	/** Tópicos MQTT esperados ({@code fleet/<fleetId>/vehicles/<vehicleId>/<tipo>}) sem usar {@code $} para rejeitar {@code \n} final. */
	private static final Pattern TOPIC_PATTERN = Pattern
			.compile("fleet/([A-Za-z0-9_-]{1,64})/vehicles/([A-Za-z0-9_-]{1,64})/(telemetry|events)");

	/** Formatos do contrato para identificadores e códigos de avaria ({@code envelope.schema.json}). */
	private static final Pattern IDENTIFIER = Pattern.compile("[A-Za-z0-9_-]{1,64}");
	private static final Pattern CODE = Pattern.compile("[A-Z][A-Z0-9_]{0,63}");

	private final JsonMapper json;

	TelemetryMessageParser(JsonMapper json) {
		this.json = json;
	}

	/** O conteúdo JSON se o tópico e o envelope forem válidos, do mesmo tipo e da mesma bicicleta. */
	private Optional<JsonNode> readMessage(String topic, String topicKind, String type, String payload) {
		if (topic == null || payload == null) {
			return Optional.empty();
		}
		Matcher topicMatcher = TOPIC_PATTERN.matcher(topic);
		if (!topicMatcher.matches() || !topicKind.equals(topicMatcher.group(3))) {
			return Optional.empty();
		}
		JsonNode message = json.readTree(payload);
		JsonNode fleetId = message.path("fleetId");
		JsonNode vehicleId = message.path("vehicleId");
		boolean valid = SUPPORTED_VERSION.matcher(message.path("schemaVersion").asString("")).matches()
				&& type.equals(message.path("type").asString(""))
				&& fleetId.isString() && topicMatcher.group(1).equals(fleetId.asString(""))
				&& vehicleId.isString() && topicMatcher.group(2).equals(vehicleId.asString(""));
		return valid ? Optional.of(message) : Optional.empty();
	}

	private static long batteryVersion(JsonNode data) {
		JsonNode version = data.get("batteryVersion");
		if (version == null) return 0;
		if (!version.isIntegralNumber() || !version.canConvertToLong() || version.asLong() < 1) {
			throw new IllegalArgumentException("Versão da bateria inválida");
		}
		return version.asLong();
	}

	private static UUID faultId(JsonNode data) {
		String id = data.path("faultId").asString("");
		return id.matches("[a-fA-F0-9]{8}(-[a-fA-F0-9]{4}){3}-[a-fA-F0-9]{12}") ? UUID.fromString(id) : null;
	}

	/** Só uma avaria que acabou de aparecer; vazio para os outros eventos e para mensagens inválidas. */
	Optional<VehicleFault> parseFault(String topic, String payload) {
		try {
			JsonNode message = readMessage(topic, "events", "event", payload).orElse(null);
			if (message == null) {
				return Optional.empty();
			}
			JsonNode data = message.path("data");
			String code = textMatching(data.path("faultCode"), CODE);
			if (code == null || !"FAULT_RAISED".equals(data.path("eventType").asString(""))) {
				return Optional.empty();
			}
			return Optional.of(new VehicleFault(message.path("vehicleId").asString(""), code,
					"CRITICAL".equals(data.path("severity").asString("")),
					Instant.parse(message.path("timestamp").asString("")), faultId(data)));
		} catch (JacksonException | DateTimeParseException e) {
			return Optional.empty();
		}
	}

	/** Vazio se o tópico ou a mensagem não forem telemetria válida: uma mensagem má nunca deve parar a subscrição. */
	Optional<TelemetryReading> parse(String topic, String payload) {
		try {
			JsonNode message = readMessage(topic, "telemetry", "telemetry", payload).orElse(null);
			if (message == null) {
				return Optional.empty();
			}
			String vehicleId = message.path("vehicleId").asString("");
			JsonNode messageIdNode = message.path("messageId");
			if (!messageIdNode.isString()) {
				return Optional.empty();
			}
			String messageId = messageIdNode.asString("");
			if (messageId.isBlank()) {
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
					textMatching(data.path("faultCode"), CODE), faultId(data), batteryVersion(data)));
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
