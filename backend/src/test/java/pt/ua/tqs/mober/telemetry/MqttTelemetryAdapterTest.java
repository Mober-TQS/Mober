package pt.ua.tqs.mober.telemetry;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

import pt.ua.tqs.mober.fleet.FleetTelemetry;
import pt.ua.tqs.mober.fleet.TelemetryReading;
import pt.ua.tqs.mober.fleet.VehicleFault;
import pt.ua.tqs.mober.fleet.VehicleSync;
import pt.ua.tqs.mober.maintenance.TelemetryFaultService;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Ciclo de vida e tratamento de mensagens do adaptador MQTT sem precisar de um broker real.
 */
class MqttTelemetryAdapterTest {

	@Test
	void connectsToBrokerOnlyAfterApplicationRunnersFinish() throws Exception {
		AtomicBoolean seedFinished = new AtomicBoolean(false);
		AtomicBoolean connectedBeforeSeedFinished = new AtomicBoolean(false);
		CountDownLatch firstConnection = new CountDownLatch(1);

		try (ServerSocket fakeBroker = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
			Thread acceptThread = Thread.ofPlatform().daemon().start(() -> {
				while (!fakeBroker.isClosed()) {
					try (Socket accepted = fakeBroker.accept()) {
						if (firstConnection.getCount() > 0) {
							connectedBeforeSeedFinished.set(!seedFinished.get());
							firstConnection.countDown();
						}
					} catch (IOException ignored) {
						break;
					}
				}
			});

			ConfigurableApplicationContext context = new SpringApplicationBuilder(StartupOrderConfig.class)
					.web(WebApplicationType.NONE)
					.properties(
							"mober.telemetry.mqtt.host=127.0.0.1",
							"mober.telemetry.mqtt.port=" + fakeBroker.getLocalPort(),
							"spring.main.banner-mode=off")
					.initializers(ctx -> {
						ctx.getBeanFactory().registerSingleton("seedFinished", seedFinished);
						ctx.getBeanFactory().registerSingleton("firstConnection", firstConnection);
					})
					.run();
			try {
				assertThat(firstConnection.await(5, TimeUnit.SECONDS)).isTrue();
				assertThat(connectedBeforeSeedFinished).isFalse();
			} finally {
				context.close();
				fakeBroker.close();
				acceptThread.join(1000);
			}
		}
	}

	@Test
	void forwardsReadingWhenTopicMatchesPayload() {
		FleetTelemetry fleetTelemetry = mock(FleetTelemetry.class);
		when(fleetTelemetry.record(any())).thenReturn(true);
		MqttTelemetryAdapter adapter = newAdapter(fleetTelemetry);

		adapter.onMessage("fleet/fleet-01/vehicles/bike-0042/telemetry",
				validPayload("fleet-01", "bike-0042").getBytes(StandardCharsets.UTF_8));

		verify(fleetTelemetry, times(1)).record(
				new TelemetryReading("bike-0042", new BigDecimal("78.5"), Instant.parse("2026-11-10T10:00:00Z"),
						java.util.UUID.fromString("7d9f2c4e-3b1a-4e55-9a60-0c1f8f6b1a01"), null, null,
						pt.ua.tqs.mober.fleet.Bicycle.LockState.LOCKED, "hub-03", null, null));
	}

	/** Uma leitura antiga (por exemplo, a retida no broker) não pode dar ordens com base num estado ultrapassado. */
	@Test
	void onlyAnAcceptedReadingIsUsedToCorrectTheVehicle() {
		FleetTelemetry fleetTelemetry = mock(FleetTelemetry.class);
		when(fleetTelemetry.record(any())).thenReturn(false, true);
		MqttTelemetryAdapter adapter = newAdapter(fleetTelemetry);
		byte[] payload = validPayload("fleet-01", "bike-0042").getBytes(StandardCharsets.UTF_8);

		adapter.onMessage("fleet/fleet-01/vehicles/bike-0042/telemetry", payload);
		verifyNoInteractions(sync);
		adapter.onMessage("fleet/fleet-01/vehicles/bike-0042/telemetry", payload);

		verify(sync, times(1)).reconcile(any());
	}

	@Test
	void ignoresMessageWhenTopicVehicleIdDiffersFromPayload() {
		FleetTelemetry fleetTelemetry = mock(FleetTelemetry.class);
		MqttTelemetryAdapter adapter = newAdapter(fleetTelemetry);

		adapter.onMessage("fleet/fleet-01/vehicles/other-bike/telemetry",
				validPayload("fleet-01", "bike-0042").getBytes(StandardCharsets.UTF_8));

		verifyNoInteractions(fleetTelemetry);
	}

	@Test
	void ignoresMessageWhenTopicFleetIdDiffersFromPayload() {
		FleetTelemetry fleetTelemetry = mock(FleetTelemetry.class);
		MqttTelemetryAdapter adapter = newAdapter(fleetTelemetry);

		adapter.onMessage("fleet/other-fleet/vehicles/bike-0042/telemetry",
				validPayload("fleet-01", "bike-0042").getBytes(StandardCharsets.UTF_8));

		verifyNoInteractions(fleetTelemetry);
	}

	@Test
	void ignoresNullTopicOrNullPayloadWithoutThrowing() {
		FleetTelemetry fleetTelemetry = mock(FleetTelemetry.class);
		MqttTelemetryAdapter adapter = newAdapter(fleetTelemetry);
		byte[] payload = validPayload("fleet-01", "bike-0042").getBytes(StandardCharsets.UTF_8);

		assertThatCode(() -> {
			adapter.onMessage(null, payload);
			adapter.onMessage("fleet/fleet-01/vehicles/bike-0042/telemetry", null);
		}).doesNotThrowAnyException();

		verifyNoInteractions(fleetTelemetry);
	}

	@Test
	void catchesRuntimeExceptionFromFleetTelemetryWithoutPropagating() {
		FleetTelemetry fleetTelemetry = mock(FleetTelemetry.class);
		when(fleetTelemetry.record(any())).thenThrow(new RuntimeException("erro transitório da BD"));
		MqttTelemetryAdapter adapter = newAdapter(fleetTelemetry);
		byte[] payload = validPayload("fleet-01", "bike-0042").getBytes(StandardCharsets.UTF_8);

		assertThatCode(() -> adapter.onMessage("fleet/fleet-01/vehicles/bike-0042/telemetry", payload))
				.doesNotThrowAnyException();

		verify(fleetTelemetry, times(1)).record(any());
	}

	/** Se o evento se perder, a telemetria dá a mesma avaria; e antes de corrigir a bicicleta é preciso tratá-la. */
	@Test
	void theFaultInTheTelemetryIsHandledBeforeTheVehicleIsCorrected() {
		FleetTelemetry fleetTelemetry = mock(FleetTelemetry.class);
		when(fleetTelemetry.record(any())).thenReturn(true);
		String payload = validPayload("fleet-01", "bike-0042")
				.replace("\"faultCode\": null", "\"faultCode\": \"BATTERY_OVERHEAT\"");

		newAdapter(fleetTelemetry).onMessage("fleet/fleet-01/vehicles/bike-0042/telemetry",
				payload.getBytes(StandardCharsets.UTF_8));

		InOrder order = inOrder(fleetTelemetry, faults, sync);
		order.verify(fleetTelemetry).record(any());
		order.verify(faults).handle(new VehicleFault("bike-0042", "BATTERY_OVERHEAT", true,
				Instant.parse("2026-11-10T10:00:00Z")));
		order.verify(sync).reconcile(any());
	}

	@Test
	void anEventThatFailsOrIsInvalidDoesNotStopTheSubscription() {
		MqttTelemetryAdapter adapter = newAdapter(mock(FleetTelemetry.class));
		doThrow(new IllegalStateException("base de dados em baixo")).when(faults).handle(any());
		String event = """
				{"schemaVersion": "1.1.0", "messageId": "0b8e5a62-5d6e-4c0a-8d11-2f6c0b9f4a02", "type": "event",
				 "timestamp": "2026-11-10T10:00:00Z", "fleetId": "fleet-01", "vehicleId": "bike-0042",
				 "data": {"eventType": "FAULT_RAISED", "severity": "WARNING", "faultCode": "FLAT_TIRE", "lockState": null}}""";

		assertThatCode(() -> {
			adapter.onEvent("fleet/fleet-01/vehicles/bike-0042/events", event.getBytes(StandardCharsets.UTF_8));
			adapter.onEvent("fleet/fleet-01/vehicles/bike-0042/events", null);
			adapter.onEvent(null, event.getBytes(StandardCharsets.UTF_8));
		}).doesNotThrowAnyException();

		verify(faults, times(1)).handle(any());
	}

	private final VehicleSync sync = mock(VehicleSync.class);
	private final TelemetryFaultService faults = mock(TelemetryFaultService.class);

	private MqttTelemetryAdapter newAdapter(FleetTelemetry fleetTelemetry) {
		return new MqttTelemetryAdapter(
				new TelemetryProperties("127.0.0.1", 1883, "fleet/+/vehicles/+/telemetry",
						"fleet/+/vehicles/+/events", "test-client"),
				new JsonMapper(),
				fleetTelemetry,
				faults,
				sync);
	}

	private static String validPayload(String fleetId, String vehicleId) {
		return """
				{"schemaVersion": "1.0.0", "messageId": "7d9f2c4e-3b1a-4e55-9a60-0c1f8f6b1a01", "type": "telemetry",
				 "timestamp": "2026-11-10T10:00:00Z", "fleetId": "%s", "vehicleId": "%s",
				 "data": {"batteryPercent": 78.5, "lockState": "locked", "position": null, "hubId": "hub-03", "faultCode": null}}"""
				.formatted(fleetId, vehicleId);
	}

	@Configuration(proxyBeanMethods = false)
	@EnableConfigurationProperties(TelemetryProperties.class)
	@Import(MqttTelemetryAdapter.class)
	static class StartupOrderConfig {

		@Bean
		JsonMapper jsonMapper() {
			return new JsonMapper();
		}

		@Bean
		FleetTelemetry fleetTelemetry() {
			return mock(FleetTelemetry.class);
		}

		@Bean
		TelemetryFaultService telemetryFaults() {
			return mock(TelemetryFaultService.class);
		}

		@Bean
		VehicleSync vehicleSync() {
			return mock(VehicleSync.class);
		}

		@Bean
		ApplicationRunner simulatedSeedRunner(AtomicBoolean seedFinished, CountDownLatch firstConnection) {
			return args -> {
				// Se o adaptador já tiver tentado ligar em @PostConstruct, a ligação TCP chega aqui dentro
				firstConnection.await(300, TimeUnit.MILLISECONDS);
				seedFinished.set(true);
			};
		}
	}
}
