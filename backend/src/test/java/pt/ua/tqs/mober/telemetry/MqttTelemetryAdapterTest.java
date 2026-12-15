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
import pt.ua.tqs.mober.fleet.VehicleSync;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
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

	private final VehicleSync sync = mock(VehicleSync.class);

	private MqttTelemetryAdapter newAdapter(FleetTelemetry fleetTelemetry) {
		return new MqttTelemetryAdapter(
				new TelemetryProperties("127.0.0.1", 1883, "fleet/+/vehicles/+/telemetry", "test-client"),
				new JsonMapper(),
				fleetTelemetry,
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
