package pt.ua.tqs.mober.fleet;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import com.hivemq.client.mqtt.mqtt5.Mqtt5Client;
import com.microsoft.playwright.*;
import com.microsoft.playwright.assertions.PlaywrightAssertions;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;
import pt.ua.tqs.mober.TestDatabaseConfig;
import pt.ua.tqs.mober.user.*;

/** Percurso de levantamento e aviso através do browser, PostgreSQL, broker e simulador. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestDatabaseConfig.class)
class PickupBatteryWebIT {
    private static Network network;
    private static GenericContainer<?> broker;
    private static GenericContainer<?> simulator;
    @LocalServerPort int port;
    @Autowired UserRepository users;
    @Autowired HubRepository hubs;
    @Autowired BicycleRepository bicycles;
    @Autowired PasswordEncoder passwords;

    @DynamicPropertySource
    static void services(DynamicPropertyRegistry properties) throws Exception {
        network = Network.newNetwork();
        broker = new GenericContainer<>(DockerImageName.parse("eclipse-mosquitto:2.0.22"))
                .withNetwork(network).withNetworkAliases("broker").withCommand("mosquitto", "-c", "/mosquitto-no-auth.conf")
                .withExposedPorts(1883).waitingFor(Wait.forListeningPort());
        try {
            broker.start();
            Path dir = Path.of("../simulator").toAbsolutePath().normalize();
            Path log = Files.createTempFile("mober-e2e-simulator-", ".log");
            try {
                Process build = new ProcessBuilder("sh", "./mvnw", "--batch-mode", "--no-transfer-progress", "-DskipTests", "package")
                        .directory(dir.toFile()).redirectErrorStream(true).redirectOutput(log.toFile()).start();
                if (!build.waitFor(5, TimeUnit.MINUTES)) {
                    build.destroyForcibly();
                    throw new IllegalStateException("A construção do simulador excedeu o tempo limite.");
                }
                if (build.exitValue() != 0) throw new IllegalStateException("Falhou a construção do simulador: " + Files.readString(log));
            } finally { Files.deleteIfExists(log); }
            simulator = new GenericContainer<>(DockerImageName.parse("eclipse-temurin:21-jre-alpine"))
                    .withNetwork(network).withEnv("SIMULATOR_MQTT_HOST", "broker").withEnv("SIMULATOR_MQTT_PORT", "1883")
                    .withEnv("SIMULATOR_SCENARIO_FILE", "file:/tmp/scenario.yml")
                    .withCopyFileToContainer(MountableFile.forHostPath(dir.resolve("target/telemetry-simulator-1.0.0.jar")), "/tmp/simulator.jar")
                    .withCopyFileToContainer(MountableFile.forClasspathResource("mqtt-unlock-scenario.yml"), "/tmp/scenario.yml")
                    .withCommand("java", "-jar", "/tmp/simulator.jar")
                    .waitingFor(Wait.forLogMessage(".*Listening for commands on.*", 1)).withStartupTimeout(Duration.ofMinutes(3));
            simulator.start();
            properties.add("mober.mqtt.host", broker::getHost);
            properties.add("mober.mqtt.port", () -> broker.getMappedPort(1883));
            properties.add("mober.telemetry.mqtt.host", broker::getHost);
            properties.add("mober.telemetry.mqtt.port", () -> broker.getMappedPort(1883));
            properties.add("mober.pickup.recovery-initial-delay-ms", () -> 3600000);
        } catch (Exception ex) { stop(); throw ex; }
    }

    @AfterAll
    static void stop() {
        if (simulator != null) simulator.stop();
        if (broker != null) broker.stop();
        if (network != null) network.close();
    }

    @Test
    void courierUnlocksBikeAndSeesReplacementAtFirstReadingBelowThreshold() throws Exception {
        String email = "e2e-" + UUID.randomUUID() + "@example.org";
        String password = "password-de-teste";
        users.saveAndFlush(new User("Estafeta", email, passwords.encode(password), Role.COURIER));
        Hub hub = hubs.saveAndFlush(new Hub("e2e-hub", "Posto E2E", BigDecimal.valueOf(40.63), BigDecimal.valueOf(-8.65), 4));
        Bicycle chosen = new Bicycle("test-bike-1", hub);
        chosen.setBatteryPercent(new BigDecimal("95"));
        bicycles.saveAndFlush(chosen);
        Bicycle replacement = new Bicycle("replacement-bike", hub);
        replacement.setBatteryPercent(new BigDecimal("75"));
        bicycles.saveAndFlush(replacement);
        try (Playwright playwright = Playwright.create(); Browser browser = playwright.chromium().launch(new BrowserType.LaunchOptions().setHeadless(true));
             BrowserContext context = browser.newContext()) {
            Page page = context.newPage();
            page.navigate("http://localhost:" + port + "/index.html");
            page.getByLabel("Email").fill(email);
            page.getByLabel("Password").fill(password);
            page.locator("#submit-btn").click();
            PlaywrightAssertions.assertThat(page.locator("#stations")).containsText("Posto E2E");
            page.locator("#stations button").filter(new Locator.FilterOptions().setHasText("Posto E2E")).click();
            page.getByLabel("Levantar bicicleta test-bike-1").click();
            PlaywrightAssertions.assertThat(page.locator("#ride-status")).containsText("test-bike-1",
                    new com.microsoft.playwright.assertions.LocatorAssertions.ContainsTextOptions().setTimeout(30000));
            var publisher = Mqtt5Client.builder().identifier("web-battery-" + UUID.randomUUID())
                    .serverHost(broker.getHost()).serverPort(broker.getMappedPort(1883)).buildBlocking();
            var scheduler = Executors.newSingleThreadScheduledExecutor();
            try {
                var battery = new AtomicInteger(13);
                publisher.connect();
                scheduler.scheduleAtFixedRate(() -> {
                    String body = "{\"schemaVersion\":\"1.0.0\",\"messageId\":\"" + UUID.randomUUID()
                            + "\",\"type\":\"telemetry\",\"timestamp\":\"" + Instant.now()
                            + "\",\"fleetId\":\"mober-fleet-01\",\"vehicleId\":\"test-bike-1\",\"data\":{\"batteryPercent\":" + battery.get() + "}}";
                    publisher.publishWith().topic("fleet/mober-fleet-01/vehicles/test-bike-1/telemetry")
                            .payload(body.getBytes(StandardCharsets.UTF_8)).send();
                }, 0, 500, TimeUnit.MILLISECONDS);
                PlaywrightAssertions.assertThat(page.locator("#low-battery-alert")).containsText("Bateria baixa",
                        new com.microsoft.playwright.assertions.LocatorAssertions.ContainsTextOptions().setTimeout(30000));
                PlaywrightAssertions.assertThat(page.locator("#replacement-mode")).hasAttribute("aria-pressed", "true");
                PlaywrightAssertions.assertThat(page.locator("#stations")).containsText("Posto E2E");
                page.locator("#stations button").filter(new Locator.FilterOptions().setHasText("Posto E2E")).click();
                PlaywrightAssertions.assertThat(page.locator("#details")).containsText("replacement-bike · 75%");
                page.locator("#replacement-mode").click();
                PlaywrightAssertions.assertThat(page.locator("#replacement-mode")).hasAttribute("aria-pressed", "false");
                battery.set(5);
                PlaywrightAssertions.assertThat(page.locator("#low-battery-alert")).containsText("Bateria crítica",
                        new com.microsoft.playwright.assertions.LocatorAssertions.ContainsTextOptions().setTimeout(30000));
                PlaywrightAssertions.assertThat(page.locator("#ride-status")).containsText("test-bike-1");
                PlaywrightAssertions.assertThat(page.locator("#replacement-mode")).hasAttribute("aria-pressed", "false");
            } finally {
                scheduler.shutdownNow();
                scheduler.awaitTermination(5, TimeUnit.SECONDS);
                publisher.disconnect();
            }
        }
    }
}
