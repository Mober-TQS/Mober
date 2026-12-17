package pt.ua.tqs.mober.telemetry;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;

import com.hivemq.client.mqtt.mqtt5.Mqtt5BlockingClient;
import com.hivemq.client.mqtt.mqtt5.Mqtt5Client;

import pt.ua.tqs.mober.TestDatabaseConfig;
import pt.ua.tqs.mober.fleet.Bicycle;
import pt.ua.tqs.mober.fleet.BicycleRepository;
import pt.ua.tqs.mober.fleet.FleetTelemetry;
import pt.ua.tqs.mober.fleet.TelemetryReading;
import pt.ua.tqs.mober.fleet.VehicleFault;
import pt.ua.tqs.mober.maintenance.TelemetryFaultService;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.after;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.verify;

/**
 * Ligação ponta a ponta à telemetria: o mesmo broker do docker-compose (Mosquitto), o cenário real do simulador
 * ({@code mober.yml}) e mensagens no formato do contrato. O simulador em si não arranca: o teste publica como ele.
 */
@SpringBootTest
@Import(TestDatabaseConfig.class)
class MqttTelemetryIT {

	private static final String BIKE = "mober-bike-0001";
	private static final String BACKEND_CLIENT_ID = "mober-backend-it";
	private static final BigDecimal MIN_BATTERY = BigDecimal.valueOf(75);

	static final GenericContainer<?> BROKER = new GenericContainer<>("eclipse-mosquitto:2.0.22")
			.withCommand("mosquitto", "-c", "/mosquitto-no-auth.conf")
			.withExposedPorts(1883)
			.waitingFor(Wait.forLogMessage(".*mosquitto version .* running.*", 1));

	static {
		BROKER.start();
	}

	@DynamicPropertySource
	static void telemetry(DynamicPropertyRegistry registry) {
		registry.add("mober.telemetry.mqtt.host", BROKER::getHost);
		registry.add("mober.telemetry.mqtt.port", () -> BROKER.getMappedPort(1883));
		registry.add("mober.telemetry.mqtt.client-id", () -> BACKEND_CLIENT_ID);
		registry.add("mober.seed.scenario", () -> "file:../simulator/src/main/resources/scenarios/mober.yml");
	}

	@AfterAll
	static void stopBroker() {
		BROKER.stop();
	}

	@Autowired
	BicycleRepository bicycles;

	@Autowired
	TransactionTemplate transaction;

	@MockitoSpyBean
	FleetTelemetry fleetTelemetry;

	@MockitoBean
	TelemetryFaultService faults;

	@Test
	void theSimulatorBicyclesExistAndTheirBatteryFollowsTheTelemetry() {
		assertThat(bicycles.count()).isEqualTo(20);
		assertThat(bicycles.findByCurrentHubIdentifier("hub-glicinias")).extracting(Bicycle::getFleetId).contains(BIKE);

		Mqtt5BlockingClient simulator = connect(UUID.randomUUID().toString());
		try {
			// Repete a leitura até o backend a aplicar: a subscrição é feita em segundo plano, depois do arranque
			await().atMost(Duration.ofSeconds(10)).pollInterval(Duration.ofMillis(500)).untilAsserted(() -> {
				publish(simulator, "95", Instant.now());
				assertThat(eligible()).isTrue();
			});

			// Enviada já com a subscrição ativa: a leitura seguinte prova que a mensagem má não a interrompeu
			publish(simulator, "não é telemetria");
			publish(simulator, "40", Instant.now().plusSeconds(10));
			await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
				assertThat(bicycles.findByFleetId(BIKE).orElseThrow().getBatteryPercent()).isEqualByComparingTo("40");
				assertThat(eligible()).isFalse();
			});
		} finally {
			simulator.disconnect();
		}
	}

	@Test
	void afterReconnectingToTheBrokerEachReadingIsStillProcessedOnlyOnce() {
		Mqtt5BlockingClient simulator = connect(UUID.randomUUID().toString());
		try {
			awaitDelivery(simulator, "sonda-antes");

			// Um segundo cliente com o mesmo identificador faz o broker desligar o backend, que volta a ligar-se
			connect(BACKEND_CLIENT_ID).disconnect();
			awaitDelivery(simulator, "sonda-depois");

			publish(simulator, "leitura-unica", reading("leitura-unica", "50", Instant.now()));

			// Espera o tempo todo antes de contar: uma entrega duplicada chegaria logo a seguir à primeira
			verify(fleetTelemetry, after(1000).times(1)).record(readingOf("leitura-unica"));
		} finally {
			simulator.disconnect();
		}
	}

	/** Os eventos têm tópico e subscrição próprios (SCRUM-300). O que se faz à avaria é testado à parte. */
	@Test
	void aFaultEventPublishedByTheSimulatorReachesTheFaultService() {
		Mqtt5BlockingClient simulator = connect(UUID.randomUUID().toString());
		try {
			String event = """
					{"schemaVersion": "1.1.0", "messageId": "%s", "type": "event",
					 "timestamp": "2026-12-15T10:00:00Z", "fleetId": "mober-fleet-01", "vehicleId": "%s",
					 "data": {"eventType": "FAULT_RAISED", "severity": "CRITICAL", "faultCode": "BATTERY_OVERHEAT", "lockState": null}}"""
					.formatted(UUID.randomUUID(), BIKE);
			await().atMost(Duration.ofSeconds(15)).pollInterval(Duration.ofMillis(500)).untilAsserted(() -> {
				simulator.publishWith().topic("fleet/mober-fleet-01/vehicles/" + BIKE + "/events")
						.payload(event.getBytes(StandardCharsets.UTF_8)).send();
				verify(faults, atLeastOnce()).handle(
						new VehicleFault(BIKE, "BATTERY_OVERHEAT", true, Instant.parse("2026-12-15T10:00:00Z")));
			});
		} finally {
			simulator.disconnect();
		}
	}

	/** Publica até o backend receber: a subscrição é feita em segundo plano. */
	private void awaitDelivery(Mqtt5BlockingClient simulator, String vehicleId) {
		await().atMost(Duration.ofSeconds(15)).pollInterval(Duration.ofMillis(500)).untilAsserted(() -> {
			publish(simulator, vehicleId, reading(vehicleId, "50", Instant.now()));
			verify(fleetTelemetry, atLeastOnce()).record(readingOf(vehicleId));
		});
	}

	private static TelemetryReading readingOf(String vehicleId) {
		return argThat(reading -> reading != null && reading.fleetId().equals(vehicleId));
	}

	private static Mqtt5BlockingClient connect(String clientId) {
		Mqtt5BlockingClient client = Mqtt5Client.builder()
				.identifier(clientId)
				.serverHost(BROKER.getHost())
				.serverPort(BROKER.getMappedPort(1883))
				.buildBlocking();
		client.connect();
		return client;
	}

	/** Numa transação: a elegibilidade lê o hub, que a bicicleta carrega só quando é preciso. */
	private boolean eligible() {
		return transaction.execute(status -> bicycles.findByFleetId(BIKE).orElseThrow().isEligibleForBooking(MIN_BATTERY));
	}

	private static void publish(Mqtt5BlockingClient client, String battery, Instant timestamp) {
		publish(client, reading(BIKE, battery, timestamp));
	}

	private static String reading(String vehicleId, String battery, Instant timestamp) {
		return TelemetryMessageParserTest.message("1.0.0", "telemetry", vehicleId, battery, timestamp.toString());
	}

	private static void publish(Mqtt5BlockingClient client, String payload) {
		publish(client, BIKE, payload);
	}

	private static void publish(Mqtt5BlockingClient client, String vehicleId, String payload) {
		client.publishWith()
				.topic("fleet/mober-fleet-01/vehicles/" + vehicleId + "/telemetry")
				.payload(payload.getBytes(StandardCharsets.UTF_8))
				.send();
	}
}
