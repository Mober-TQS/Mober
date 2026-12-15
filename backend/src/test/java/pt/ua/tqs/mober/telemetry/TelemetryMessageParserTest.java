package pt.ua.tqs.mober.telemetry;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import tools.jackson.databind.json.JsonMapper;

import pt.ua.tqs.mober.fleet.Bicycle;
import pt.ua.tqs.mober.fleet.TelemetryReading;
import pt.ua.tqs.mober.fleet.VehicleFault;

import static org.assertj.core.api.Assertions.assertThat;

/** Contrato de telemetria do simulador (versão 1.x): o que se aproveita e o que se ignora sem falhar. */
class TelemetryMessageParserTest {

	/** Exemplos publicados com o contrato: se o simulador mudar o formato, estes testes avisam. */
	private static final Path EXAMPLES = Path.of("../simulator/contract/examples");

	private final TelemetryMessageParser parser = new TelemetryMessageParser(new JsonMapper());

	@ParameterizedTest
	@CsvSource({
			"telemetry-in-hub.json,             bike-0042,    78.5, 2026-11-10T10:00:00Z",
			"telemetry-moving-no-hub.json,      bike-0042,    74,   2026-11-10T10:07:30Z",
			"telemetry-hub-only-with-fault.json, scooter-0007, 12,   2026-11-10T10:12:00Z" })
	void aValidContractExampleGivesTheBicycleBatteryAndTime(String file, String vehicleId, BigDecimal battery,
			Instant timestamp) throws IOException {
		String topic = "fleet/fleet-01/vehicles/" + vehicleId + "/telemetry";
		TelemetryReading reading = parser.parse(topic, Files.readString(EXAMPLES.resolve("valid").resolve(file)))
				.orElseThrow();

		assertThat(reading.fleetId()).isEqualTo(vehicleId);
		assertThat(reading.batteryPercent()).isEqualByComparingTo(battery);
		assertThat(reading.timestamp()).isEqualTo(timestamp);
	}

	@ParameterizedTest
	@ValueSource(strings = {
			"telemetry-bad-schema-version.json",
			"telemetry-missing-schema-version.json",
			"telemetry-wrong-envelope-type.json",
			"telemetry-battery-negative.json",
			"telemetry-battery-over-100.json",
			"telemetry-vehicle-id-with-slash.json" })
	void anInvalidContractExampleIsIgnored(String file) throws IOException {
		assertThat(parser.parse("fleet/fleet-01/vehicles/bike-0042/telemetry",
				Files.readString(EXAMPLES.resolve("invalid").resolve(file)))).isEmpty();
	}

	@ParameterizedTest
	@ValueSource(strings = { "0", "100" })
	void theLimitsOfTheBatteryRangeAreAccepted(String battery) {
		String message = message("1.0.0", "telemetry", "b", battery, "2026-11-10T10:00:00Z");

		assertThat(parser.parse("fleet/mober-fleet-01/vehicles/b/telemetry", message)).isPresent();
	}

	@ParameterizedTest
	@ValueSource(strings = {
			"isto não é json",
			"{\"schemaVersion\": \"2.0.0\", \"type\": \"telemetry\", \"vehicleId\": \"b\", \"timestamp\": \"2026-11-10T10:00:00Z\", \"data\": {\"batteryPercent\": 50}}",
			"{\"schemaVersion\": \"1.0.0\", \"type\": \"FAULT_RAISED\", \"vehicleId\": \"b\", \"timestamp\": \"2026-11-10T10:00:00Z\", \"data\": {\"batteryPercent\": 50}}",
			"{\"schemaVersion\": \"1.0.0\", \"type\": \"telemetry\", \"vehicleId\": \"\", \"timestamp\": \"2026-11-10T10:00:00Z\", \"data\": {\"batteryPercent\": 50}}",
			"{\"schemaVersion\": \"1.0.0\", \"type\": \"telemetry\", \"vehicleId\": \"b\", \"timestamp\": \"2026-11-10T10:00:00Z\", \"data\": {\"batteryPercent\": \"50\"}}",
			"{\"schemaVersion\": \"1.0.0\", \"type\": \"telemetry\", \"vehicleId\": \"b\", \"timestamp\": \"2026-11-10T10:00:00Z\", \"data\": {\"batteryPercent\": 100.5}}",
			"{\"schemaVersion\": \"1.0.0\", \"type\": \"telemetry\", \"vehicleId\": \"b\", \"timestamp\": \"2026-11-10T10:00:00Z\", \"data\": {\"batteryPercent\": -1}}",
			"{\"schemaVersion\": \"1.0.0\", \"type\": \"telemetry\", \"vehicleId\": \"b\", \"timestamp\": \"ontem\", \"data\": {\"batteryPercent\": 50}}" })
	void anInvalidMessageIsIgnored(String message) {
		assertThat(parser.parse("fleet/mober-fleet-01/vehicles/b/telemetry", message)).isEmpty();
	}

	@Test
	void aMatchingTopicAndPayloadIsAccepted() {
		String payload = message("fleet-01", "bike-0042");

		TelemetryReading reading = parser.parse("fleet/fleet-01/vehicles/bike-0042/telemetry", payload).orElseThrow();

		assertThat(reading.fleetId()).isEqualTo("bike-0042");
		assertThat(reading.batteryPercent()).isEqualByComparingTo("78.5");
		assertThat(reading.timestamp()).isEqualTo(Instant.parse("2026-11-10T10:00:00Z"));
	}

	@Test
	void aMismatchedFleetIdBetweenTopicAndPayloadIsIgnored() {
		String payload = message("fleet-01", "bike-0042");

		assertThat(parser.parse("fleet/other-fleet/vehicles/bike-0042/telemetry", payload)).isEmpty();
	}

	@Test
	void aMismatchedVehicleIdBetweenTopicAndPayloadIsIgnored() {
		String payload = message("fleet-01", "bike-0042");

		assertThat(parser.parse("fleet/fleet-01/vehicles/other-bike/telemetry", payload)).isEmpty();
	}

	@ParameterizedTest
	@ValueSource(strings = {
			"{\"schemaVersion\": \"1.0.0\", \"type\": \"telemetry\", \"vehicleId\": \"bike-0042\", \"timestamp\": \"2026-11-10T10:00:00Z\", \"data\": {\"batteryPercent\": 50}}",
			"{\"schemaVersion\": \"1.0.0\", \"type\": \"telemetry\", \"fleetId\": \"   \", \"vehicleId\": \"bike-0042\", \"timestamp\": \"2026-11-10T10:00:00Z\", \"data\": {\"batteryPercent\": 50}}",
			"{\"schemaVersion\": \"1.0.0\", \"type\": \"telemetry\", \"fleetId\": 123, \"vehicleId\": \"bike-0042\", \"timestamp\": \"2026-11-10T10:00:00Z\", \"data\": {\"batteryPercent\": 50}}" })
	void aMessageWithMissingBlankOrNonTextFleetIdIsIgnored(String payload) {
		assertThat(parser.parse("fleet/fleet-01/vehicles/bike-0042/telemetry", payload)).isEmpty();
	}

	@ParameterizedTest
	@NullSource
	@ValueSource(strings = {
			"fleet/fleet-01/vehicles/bike-0042/events",
			"v2/fleet/fleet-01/vehicles/bike-0042/telemetry",
			"fleet//vehicles/bike-0042/telemetry",
			"fleet/fleet-01/vehicles/bike-0042/telemetry/extra",
			"   " })
	void anInvalidTopicStructureIsIgnored(String topic) {
		assertThat(parser.parse(topic, message("fleet-01", "bike-0042"))).isEmpty();
	}

	@Test
	void aTrailingNewlineInTopicIsIgnored() {
		assertThat(parser.parse("fleet/fleet-01/vehicles/bike-0042/telemetry\n", message("fleet-01", "bike-0042")))
				.isEmpty();
	}

	@Test
	void aTrailingNewlineInJsonVehicleIdIsIgnored() {
		assertThat(parser.parse("fleet/fleet-01/vehicles/bike-0042/telemetry", message("fleet-01", "bike-0042\\n")))
				.isEmpty();
		assertThat(parser.parse("fleet/fleet-01/vehicles/bike-0042\n/telemetry", message("fleet-01", "bike-0042\\n")))
				.isEmpty();
	}

	@Test
	void aNullPayloadIsIgnored() {
		assertThat(parser.parse("fleet/fleet-01/vehicles/bike-0042/telemetry", null)).isEmpty();
	}

	@Test
	void extractsMessageIdAndOptionalPositionWhenPresent() throws IOException {
		TelemetryReading reading = parser.parse("fleet/fleet-01/vehicles/bike-0042/telemetry",
				Files.readString(EXAMPLES.resolve("valid").resolve("telemetry-moving-no-hub.json"))).orElseThrow();

		assertThat(reading.messageId()).isEqualTo(UUID.fromString("2f6b8d10-9c3e-4b7a-a5d4-6e1f0c2b3a11"));
		assertThat(reading.lat()).isEqualTo(40.6412);
		assertThat(reading.lon()).isEqualTo(-8.6501);
	}

	@Test
	void returnsNullCoordinatesWhenPositionIsNullOrAbsent() {
		String payloadWithNullPosition = message("fleet-01", "bike-0042");
		TelemetryReading readingNullPos = parser.parse("fleet/fleet-01/vehicles/bike-0042/telemetry",
				payloadWithNullPosition).orElseThrow();
		assertThat(readingNullPos.messageId()).isEqualTo(UUID.fromString("7d9f2c4e-3b1a-4e55-9a60-0c1f8f6b1a01"));
		assertThat(readingNullPos.lat()).isNull();
		assertThat(readingNullPos.lon()).isNull();

		String payloadWithoutPosition = """
				{"schemaVersion": "1.0.0", "messageId": "8d9f2c4e-3b1a-4e55-9a60-0c1f8f6b1a02", "type": "telemetry",
				 "timestamp": "2026-11-10T10:00:00Z", "fleetId": "fleet-01", "vehicleId": "bike-0042",
				 "data": {"batteryPercent": 80}}""";
		TelemetryReading readingNoPos = parser.parse("fleet/fleet-01/vehicles/bike-0042/telemetry",
				payloadWithoutPosition).orElseThrow();
		assertThat(readingNoPos.messageId()).isEqualTo(UUID.fromString("8d9f2c4e-3b1a-4e55-9a60-0c1f8f6b1a02"));
		assertThat(readingNoPos.lat()).isNull();
		assertThat(readingNoPos.lon()).isNull();
	}

	@ParameterizedTest
	@ValueSource(strings = {
			"{\"schemaVersion\": \"1.0.0\", \"type\": \"telemetry\", \"fleetId\": \"fleet-01\", \"vehicleId\": \"bike-0042\", \"timestamp\": \"2026-11-10T10:00:00Z\", \"data\": {\"batteryPercent\": 50}}",
			"{\"schemaVersion\": \"1.0.0\", \"messageId\": \"   \", \"type\": \"telemetry\", \"fleetId\": \"fleet-01\", \"vehicleId\": \"bike-0042\", \"timestamp\": \"2026-11-10T10:00:00Z\", \"data\": {\"batteryPercent\": 50}}",
			"{\"schemaVersion\": \"1.0.0\", \"messageId\": 123, \"type\": \"telemetry\", \"fleetId\": \"fleet-01\", \"vehicleId\": \"bike-0042\", \"timestamp\": \"2026-11-10T10:00:00Z\", \"data\": {\"batteryPercent\": 50}}" })
	void aMessageWithMissingBlankOrNonStringMessageIdIsIgnored(String payload) {
		assertThat(parser.parse("fleet/fleet-01/vehicles/bike-0042/telemetry", payload)).isEmpty();
	}

	@ParameterizedTest
	@ValueSource(strings = {"", "invalid", "1-2-3-4-5"})
	void rejectsMalformedMessageId(String id) {
		String payload = message("fleet-01", "bike-0042").replace("7d9f2c4e-3b1a-4e55-9a60-0c1f8f6b1a01", id);
		assertThat(parser.parse("fleet/fleet-01/vehicles/bike-0042/telemetry", payload)).isEmpty();
	}

	@Test
	void readsWhereTheBicycleIsAndWhetherItChargesAndItsFault() throws IOException {
		TelemetryReading parked = parser.parse("fleet/fleet-01/vehicles/bike-0042/telemetry",
				Files.readString(EXAMPLES.resolve("valid").resolve("telemetry-in-hub-not-charging.json"))).orElseThrow();
		assertThat(parked.hubId()).isEqualTo("hub-03");
		assertThat(parked.chargingEnabled()).isFalse();
		assertThat(parked.faultCode()).isNull();

		TelemetryReading faulty = parser.parse("fleet/fleet-01/vehicles/scooter-0007/telemetry",
				Files.readString(EXAMPLES.resolve("valid").resolve("telemetry-hub-only-with-fault.json"))).orElseThrow();
		assertThat(faulty.faultCode()).isEqualTo("BRAKE_WEAR");
		assertThat(faulty.chargingEnabled()).as("campo do contrato 1.1.0, ausente numa mensagem 1.0.0").isNull();
	}

	/** Um campo secundário estragado não deita fora a leitura da bateria. */
	@Test
	void malformedOptionalFieldsAreReadAsUnknown() {
		String payload = message("fleet-01", "bike-0042").replace("\"hubId\": \"hub-forum\"", "\"hubId\": 3")
				.replace("\"faultCode\": null", "\"faultCode\": \"não é um código\", \"chargingEnabled\": \"sim\"");

		TelemetryReading reading = parser.parse("fleet/fleet-01/vehicles/bike-0042/telemetry", payload).orElseThrow();

		assertThat(reading.batteryPercent()).isEqualByComparingTo("78.5");
		assertThat(reading.hubId()).isNull();
		assertThat(reading.faultCode()).isNull();
		assertThat(reading.chargingEnabled()).isNull();
	}

	// ---- eventos (SCRUM-300) ----

	private static final String EVENTS = "fleet/fleet-01/vehicles/bike-0042/events";

	@Test
	void aRaisedFaultGivesTheBicycleTheCodeAndTheSeverity() throws IOException {
		String warning = Files.readString(EXAMPLES.resolve("valid").resolve("event-fault-raised.json"));

		assertThat(parser.parseFault(EVENTS, warning))
				.contains(new VehicleFault("bike-0042", "BRAKE_WEAR", false, Instant.parse("2026-11-10T10:05:12Z")));
		assertThat(parser.parseFault(EVENTS, warning.replace("WARNING", "CRITICAL")))
				.hasValueSatisfying(fault -> assertThat(fault.critical()).isTrue());
	}

	/** O fim da avaria vê-se na telemetria; os outros eventos não interessam à frota. */
	@ParameterizedTest
	@ValueSource(strings = { "event-fault-cleared.json", "event-lock-changed.json", "event-unknown-type-from-newer-minor.json",
			"telemetry-in-hub.json" })
	void otherMessagesAreNotFaults(String file) throws IOException {
		assertThat(parser.parseFault(EVENTS, Files.readString(EXAMPLES.resolve("valid").resolve(file)))).isEmpty();
	}

	@Test
	void aFaultFromTheWrongTopicOrWithoutACodeIsIgnored() throws IOException {
		String raised = Files.readString(EXAMPLES.resolve("valid").resolve("event-fault-raised.json"));

		assertThat(parser.parseFault("fleet/fleet-01/vehicles/bike-0042/telemetry", raised)).isEmpty();
		assertThat(parser.parseFault("fleet/fleet-01/vehicles/other-bike/events", raised)).isEmpty();
		assertThat(parser.parseFault(EVENTS, raised.replace("\"BRAKE_WEAR\"", "null"))).isEmpty();
		assertThat(parser.parseFault(EVENTS, "isto não é json")).isEmpty();
		assertThat(parser.parseFault(EVENTS, null)).isEmpty();
	}

	@Test
	void parsesOptionalLockStateWhenPresentAndReturnsNullWhenAbsent() {
		String topic = "fleet/fleet-01/vehicles/bike-0042/telemetry";
		TelemetryReading locked = parser.parse(topic, message("fleet-01", "bike-0042")).orElseThrow();
		assertThat(locked.lockState()).isEqualTo(Bicycle.LockState.LOCKED);

		TelemetryReading unlocked = parser.parse(topic,
				message("fleet-01", "bike-0042").replace("\"locked\"", "\"unlocked\"")).orElseThrow();
		assertThat(unlocked.lockState()).isEqualTo(Bicycle.LockState.UNLOCKED);

		TelemetryReading absent = parser.parse(topic,
				message("fleet-01", "bike-0042").replace("\"lockState\": \"locked\", ", "")).orElseThrow();
		assertThat(absent.lockState()).isNull();
	}

	static String message(String fleetId, String vehicleId) {
		return """
				{"schemaVersion": "1.0.0", "messageId": "7d9f2c4e-3b1a-4e55-9a60-0c1f8f6b1a01", "type": "telemetry",
				 "timestamp": "2026-11-10T10:00:00Z", "fleetId": "%s", "vehicleId": "%s",
				 "data": {"batteryPercent": 78.5, "lockState": "locked", "position": null, "hubId": "hub-forum", "faultCode": null}}"""
				.formatted(fleetId, vehicleId);
	}

	static String message(String schemaVersion, String type, String vehicleId, String battery, String timestamp) {
		return """
				{"schemaVersion": "%s", "messageId": "%s", "type": "%s",
				 "timestamp": "%s", "fleetId": "mober-fleet-01", "vehicleId": "%s",
				 "data": {"batteryPercent": %s, "lockState": "locked", "position": null, "hubId": "hub-forum", "faultCode": null}}"""
				.formatted(schemaVersion, java.util.UUID.randomUUID(), type, timestamp, vehicleId, battery);
	}
}
