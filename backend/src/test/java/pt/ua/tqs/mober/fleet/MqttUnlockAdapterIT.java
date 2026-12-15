package pt.ua.tqs.mober.fleet;

import java.nio.file.Path;
import java.nio.file.Files;
import java.time.Clock;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.assertThat;

/** Exercita o contrato real através de contentores isolados, sem base de dados da aplicação. */
class MqttUnlockAdapterIT {
    private static Network network;
    private static GenericContainer<?> broker;
    private static GenericContainer<?> simulator;

    @BeforeAll
    static void startContainers() throws Exception {
        network = Network.newNetwork();
        broker = new GenericContainer<>(DockerImageName.parse("eclipse-mosquitto:2.0.22"))
                .withNetwork(network).withNetworkAliases("broker")
                .withCommand("mosquitto", "-c", "/mosquitto-no-auth.conf")
                .withExposedPorts(1883).waitingFor(Wait.forListeningPort());
        try {
            broker.start();
            Path simulatorDirectory = Path.of("../simulator").toAbsolutePath().normalize();
            Path buildLog = Files.createTempFile("mober-simulator-build-", ".log");
            try {
                Process build = new ProcessBuilder("sh", "./mvnw", "--batch-mode", "--no-transfer-progress",
                        "-DskipTests", "package").directory(simulatorDirectory.toFile())
                        .redirectErrorStream(true).redirectOutput(buildLog.toFile()).start();
                if (!build.waitFor(5, java.util.concurrent.TimeUnit.MINUTES)) {
                    build.destroyForcibly();
                    throw new IllegalStateException("A construção do simulador excedeu cinco minutos.");
                }
                if (build.exitValue() != 0) {
                    throw new IllegalStateException("Falhou a construção do simulador:\n" + Files.readString(buildLog));
                }
            } finally {
                Files.deleteIfExists(buildLog);
            }
            Path jar = simulatorDirectory.resolve("target/telemetry-simulator-1.0.0.jar");
            if (!Files.isRegularFile(jar)) throw new IllegalStateException("JAR do simulador não encontrado: " + jar);
            simulator = new GenericContainer<>(DockerImageName.parse("eclipse-temurin:21-jre-alpine"))
                    .withNetwork(network)
                    .withCopyFileToContainer(MountableFile.forHostPath(jar), "/tmp/simulator.jar")
                    .withCommand("java", "-jar", "/tmp/simulator.jar")
                    .withEnv("SIMULATOR_MQTT_HOST", "broker")
                    .withEnv("SIMULATOR_MQTT_PORT", "1883")
                    .withEnv("SIMULATOR_SCENARIO_FILE", "file:/tmp/mqtt-unlock-scenario.yml")
                    .withCopyFileToContainer(MountableFile.forClasspathResource("mqtt-unlock-scenario.yml"),
                            "/tmp/mqtt-unlock-scenario.yml")
                    .waitingFor(Wait.forLogMessage(".*Listening for commands on.*", 1))
                    .withStartupTimeout(Duration.ofMinutes(3));
            simulator.start();
        } catch (Exception ex) {
            stopContainers();
            throw ex;
        }
    }

    @AfterAll
    static void stopContainers() {
        if (simulator != null) simulator.stop();
        if (broker != null) broker.stop();
        if (network != null) network.close();
    }

    private MqttUnlockAdapter adapter(String fleet, Duration timeout) {
        return new MqttUnlockAdapter(broker.getHost(), broker.getMappedPort(1883), fleet,
                timeout, Clock.systemUTC(), JsonMapper.builder().build());
    }

    @Test
    void unlocksKnownVehicleAndReceivesRealRejectionForUnknownVehicle() {
        var client = adapter("mober-fleet-01", Duration.ofSeconds(10));
        var success = client.unlock("test-bike-1", UUID.randomUUID());
        assertThat(success.status()).isEqualTo(MqttUnlockAdapter.Status.COMPLETED);
        var rejection = client.unlock("unknown-bike", UUID.randomUUID());
        assertThat(rejection.status()).isEqualTo(MqttUnlockAdapter.Status.REJECTED);
        assertThat(rejection.reason()).isEqualTo("UNKNOWN_VEHICLE");
    }

    /** Os comandos do contrato 1.1.0, aceites pelo simulador real (SCRUM-300). */
    @Test
    void theSimulatorAcceptsEveryOrderTheBackendSends() {
        var client = adapter("mober-fleet-01", Duration.ofSeconds(10));
        // Um hub que o cenário de teste não tem: só é aceite porque a ordem leva a posição
        var hub = new Hub("hub-do-admin", "Hub novo", new java.math.BigDecimal("40.6300000"),
                new java.math.BigDecimal("-8.6500000"), 4);

        assertThat(java.util.List.of(VehicleOrder.parkAt(hub), VehicleOrder.LOCK, VehicleOrder.CHARGE_OFF,
                VehicleOrder.CHARGE_ON, VehicleOrder.CLEAR_FAULT)).allSatisfy(order ->
                assertThat(client.send("test-bike-1", order))
                        .isEqualTo(new MqttUnlockAdapter.Result(MqttUnlockAdapter.Status.COMPLETED, null)));
    }

    @Test
    void fleetWithoutSubscriberReturnsUnknownOnTimeout() {
        var result = adapter("no-simulator", Duration.ofSeconds(2)).unlock("test-bike-1", UUID.randomUUID());
        assertThat(result.status()).isEqualTo(MqttUnlockAdapter.Status.UNKNOWN);
    }
}
