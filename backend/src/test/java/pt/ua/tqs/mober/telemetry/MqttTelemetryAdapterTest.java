package pt.ua.tqs.mober.telemetry;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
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
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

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
		ApplicationRunner simulatedSeedRunner(AtomicBoolean seedFinished, CountDownLatch firstConnection) {
			return args -> {
				// Se o adaptador já tiver tentado ligar em @PostConstruct, a ligação TCP chega aqui dentro
				firstConnection.await(300, TimeUnit.MILLISECONDS);
				seedFinished.set(true);
			};
		}
	}
}
