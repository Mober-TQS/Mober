package pt.ua.tqs.mober.telemetry;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

/** Contrato de telemetria do simulador (versão 1.x): o que se aproveita e o que se ignora sem falhar. */
class TelemetryMessageParserTest {

	private final TelemetryMessageParser parser = new TelemetryMessageParser(new JsonMapper());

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
