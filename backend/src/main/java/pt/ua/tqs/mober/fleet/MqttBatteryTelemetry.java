package pt.ua.tqs.mober.fleet;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import com.hivemq.client.mqtt.datatypes.MqttQos;
import com.hivemq.client.mqtt.mqtt5.Mqtt5Client;
import com.hivemq.client.mqtt.mqtt5.Mqtt5AsyncClient;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Component
class MqttBatteryTelemetry {
    private static final Logger log = LoggerFactory.getLogger(MqttBatteryTelemetry.class);
    private final BatteryTelemetryService service;
    private final JsonMapper json;
    private final String fleetId;
    private final boolean enabled;
    private final Mqtt5AsyncClient client;

    MqttBatteryTelemetry(BatteryTelemetryService service, JsonMapper json,
            @Value("${mober.mqtt.host:localhost}") String host,
            @Value("${mober.mqtt.port:1883}") int port,
            @Value("${mober.mqtt.fleet-id:mober-fleet-01}") String fleetId,
            @Value("${mober.telemetry.enabled:true}") boolean enabled) {
        if (fleetId == null || !fleetId.matches("[A-Za-z0-9_-]{1,64}")) throw new IllegalArgumentException("Frota MQTT inválida.");
        this.service = service;
        this.json = json;
        this.fleetId = fleetId;
        this.enabled = enabled;
        this.client = Mqtt5Client.builder().identifier("mober-telemetry-" + UUID.randomUUID())
                .serverHost(host).serverPort(port).automaticReconnectWithDefaultConfig()
                .addConnectedListener(context -> subscribe()).buildAsync();
    }

    @PostConstruct
    void start() {
        if (enabled) client.connect().exceptionally(error -> {
            log.warn("Ligação à telemetria MQTT indisponível; será tentada novamente.");
            return null;
        });
    }

    private void subscribe() {
        client.subscribeWith().topicFilter("fleet/" + fleetId + "/vehicles/+/telemetry")
                .qos(MqttQos.AT_LEAST_ONCE).callback(message -> receive(message.getTopic().toString(), message.getPayloadAsBytes()))
                .send().whenComplete((ack, error) -> {
                    if (error != null || ack.getReasonCodes().stream().anyMatch(code -> code.isError())) {
                        log.warn("Não foi possível subscrever a telemetria MQTT.");
                    }
                });
    }

    void receive(String topic, byte[] payload) {
        if (payload == null || payload.length > 65536) return;
        try {
            JsonNode root = json.readTree(payload);
            String version = root.path("schemaVersion").asString("");
            String vehicle = root.path("vehicleId").asString("");
            String timestamp = root.path("timestamp").asString("");
            String messageId = root.path("messageId").asString("");
            JsonNode battery = root.path("data").path("batteryPercent");
            if (!version.matches("1\\.\\d+\\.\\d+") || !"telemetry".equals(root.path("type").asString(""))
                    || !fleetId.equals(root.path("fleetId").asString(""))
                    || !vehicle.matches("[A-Za-z0-9_-]{1,64}")
                    || !topic.equals("fleet/" + fleetId + "/vehicles/" + vehicle + "/telemetry")
                    || !timestamp.endsWith("Z") || !battery.isNumber()
                    || !messageId.matches("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")) return;
            service.record(vehicle, new BigDecimal(battery.toString()), Instant.parse(timestamp));
        } catch (RuntimeException ex) {
            log.debug("Telemetria MQTT inválida ou não processada", ex);
        }
    }

    @PreDestroy
    void stop() {
        if (enabled) {
            try { client.disconnect().get(2, TimeUnit.SECONDS); }
            catch (InterruptedException ex) { Thread.currentThread().interrupt(); }
            catch (Exception ex) { log.debug("Erro ao desligar telemetria MQTT", ex); }
        }
    }
}
