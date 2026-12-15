package pt.ua.tqs.mober.fleet;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import com.hivemq.client.mqtt.datatypes.MqttQos;
import com.hivemq.client.mqtt.mqtt5.Mqtt5Client;
import com.hivemq.client.mqtt.mqtt5.Mqtt5AsyncClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Envia um comando e correlaciona a resposta; resultado desconhecido nunca confirma a operação. */
@Component
class MqttUnlockAdapter {
    enum Status { COMPLETED, REJECTED, FAILED, UNKNOWN }
    record Result(Status status, String reason) { }

    private static final String COMMAND_UNLOCK = "unlock";
    private static final String COMMAND_LOCK = "lock";

    private final String host;
    private final int port;
    private final String fleetId;
    private final Duration timeout;
    private final Clock clock;
    private final JsonMapper json;

    MqttUnlockAdapter(@Value("${mober.mqtt.host:localhost}") String host,
            @Value("${mober.mqtt.port:1883}") int port,
            @Value("${mober.mqtt.fleet-id:mober-fleet-01}") String fleetId,
            @Value("${mober.mqtt.command-timeout:PT10S}") Duration timeout,
            Clock clock, JsonMapper json) {
        if (!validIdentifier(fleetId) || timeout.isZero() || timeout.isNegative()) {
            throw new IllegalArgumentException("Configuração MQTT inválida.");
        }
        this.host = host;
        this.port = port;
        this.fleetId = fleetId;
        this.timeout = timeout;
        this.clock = clock;
        this.json = json;
    }

    Result unlock(String vehicleId, UUID commandId) {
        return unlock(vehicleId, commandId, clock.instant().plus(timeout));
    }

    Result unlock(String vehicleId, UUID commandId, Instant expiresAt) {
        return sendCommand(COMMAND_UNLOCK, Map.of(), vehicleId, commandId, expiresAt);
    }

    Result unlock(String vehicleId, UUID commandId, Instant expiresAt, long version) {
        return sendCommand(COMMAND_UNLOCK, Map.of("movementVersion", version), vehicleId, commandId, expiresAt);
    }

    Result lock(String vehicleId, UUID commandId) {
        return lock(vehicleId, commandId, clock.instant().plus(timeout));
    }

    Result lock(String vehicleId, UUID commandId, Instant expiresAt) {
        return sendCommand(COMMAND_LOCK, Map.of(), vehicleId, commandId, expiresAt);
    }

    Result send(String vehicleId, VehicleOrder order) {
        return sendCommand(order.command(), order.data(), vehicleId, UUID.randomUUID(), clock.instant().plus(timeout));
    }

    private Result sendCommand(String command, Map<String, Object> arguments, String vehicleId, UUID commandId,
            Instant expiresAt) {
        if (!validIdentifier(vehicleId) || commandId == null) {
            throw new IllegalArgumentException("Identificador de bicicleta ou comando inválido.");
        }
        String base = "fleet/" + fleetId + "/vehicles/" + vehicleId;
        Mqtt5AsyncClient client = Mqtt5Client.builder().identifier("mober-" + command + "-" + UUID.randomUUID())
                .serverHost(host).serverPort(port).buildAsync();
        CompletableFuture<Result> response = new CompletableFuture<>();
        Duration remaining = Duration.between(clock.instant(), expiresAt);
        if (remaining.isNegative() || remaining.isZero()) return new Result(Status.UNKNOWN, "EXPIRED_BEFORE_SEND");
        long deadline = System.nanoTime() + (remaining.compareTo(timeout) < 0 ? remaining : timeout).toNanos();
        try {
            await(client.connect(), deadline);
            var subscription = await(client.subscribeWith().topicFilter(base + "/responses")
                    .qos(MqttQos.AT_LEAST_ONCE).callback(message -> {
                        Result result = parseResponse(message.getTopic().toString(), message.getPayloadAsBytes(),
                                vehicleId, commandId, command);
                        if (result != null) response.complete(result);
                    }).send(), deadline);
            if (subscription.getReasonCodes().stream().anyMatch(code -> code.isError())) {
                return new Result(Status.UNKNOWN, "SUBSCRIPTION_FAILED");
            }
            Instant now = clock.instant();
            Map<String, Object> data = new LinkedHashMap<>(arguments);
            data.put("commandId", commandId.toString());
            data.put("expiresAt", expiresAt.toString());
            String payload = json.writeValueAsString(Map.of(
                    "schemaVersion", "1.1.0", "messageId", UUID.randomUUID().toString(),
                    "type", "command", "timestamp", now.toString(), "fleetId", fleetId,
                    "vehicleId", vehicleId, "data", data));
            await(client.publishWith().topic(base + "/commands/" + command).qos(MqttQos.AT_LEAST_ONCE)
                    .payload(payload.getBytes(StandardCharsets.UTF_8)).send(), deadline);
            return await(response, deadline);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return new Result(Status.UNKNOWN, "INTERRUPTED");
        } catch (Exception ex) {
            return new Result(Status.UNKNOWN, "COMMUNICATION_FAILURE");
        } finally {
            client.disconnect();
        }
    }

    Result parseResponse(String topic, byte[] payload, String vehicleId, UUID commandId) {
        return parseResponse(topic, payload, vehicleId, commandId, COMMAND_UNLOCK);
    }

    Result parseResponse(String topic, byte[] payload, String vehicleId, UUID commandId, String expectedCommand) {
        try {
            JsonNode root = json.readTree(payload);
            JsonNode data = root.path("data");
            String messageId = root.path("messageId").asString("");
            String timestamp = root.path("timestamp").asString("");
            if (!messageId.matches("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")
                    || !timestamp.endsWith("Z")) return null;
            Instant.parse(timestamp);
            if (!topic.equals("fleet/" + fleetId + "/vehicles/" + vehicleId + "/responses")
                    || !root.path("schemaVersion").asString("").matches("1\\.\\d+\\.\\d+")
                    || !"response".equals(root.path("type").asString())
                    || !fleetId.equals(root.path("fleetId").asString())
                    || !vehicleId.equals(root.path("vehicleId").asString())
                    || !commandId.toString().equals(data.path("commandId").asString())
                    || !expectedCommand.equals(data.path("command").asString())) return null;
            Status status = Status.valueOf(data.path("status").asString());
            if (status == Status.UNKNOWN) return null;
            JsonNode reason = data.path("reason");
            if (reason.isMissingNode() || (!reason.isNull() && !reason.isString())) return null;
            return new Result(status, reason.isNull() ? null : reason.asString());
        } catch (RuntimeException ex) {
            return null;
        }
    }

    private static boolean validIdentifier(String value) {
        return value != null && !value.isBlank() && value.indexOf('/') < 0 && value.indexOf('+') < 0
                && value.indexOf('#') < 0 && value.indexOf('\0') < 0;
    }

    private static <T> T await(CompletableFuture<T> future, long deadline) throws Exception {
        long remaining = deadline - System.nanoTime();
        if (remaining <= 0) throw new java.util.concurrent.TimeoutException();
        return future.get(remaining, TimeUnit.NANOSECONDS);
    }
}
