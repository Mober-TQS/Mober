package pt.ua.tqs.mober.telemetry;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import tools.jackson.databind.json.JsonMapper;

import pt.ua.tqs.mober.fleet.TelemetryReading;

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
		TelemetryReading reading = parser.parse(Files.readString(EXAMPLES.resolve("valid").resolve(file))).orElseThrow();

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
			"telemetry-battery-over-100.json" })
	void anInvalidContractExampleIsIgnored(String file) throws IOException {
		assertThat(parser.parse(Files.readString(EXAMPLES.resolve("invalid").resolve(file)))).isEmpty();
	}

	@ParameterizedTest
	@ValueSource(strings = { "0", "100" })
	void theLimitsOfTheBatteryRangeAreAccepted(String battery) {
		String message = message("1.0.0", "telemetry", "b", battery, "2026-11-10T10:00:00Z");

		assertThat(parser.parse(message)).isPresent();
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
		assertThat(parser.parse(message)).isEmpty();
	}

	static String message(String schemaVersion, String type, String vehicleId, String battery, String timestamp) {
		return """
				{"schemaVersion": "%s", "messageId": "7d9f2c4e-3b1a-4e55-9a60-0c1f8f6b1a01", "type": "%s",
				 "timestamp": "%s", "fleetId": "mober-fleet-01", "vehicleId": "%s",
				 "data": {"batteryPercent": %s, "lockState": "locked", "position": null, "hubId": "hub-forum", "faultCode": null}}"""
				.formatted(schemaVersion, type, timestamp, vehicleId, battery);
	}
}
