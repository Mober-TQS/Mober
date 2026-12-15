package pt.ua.tqs.mober.telemetry;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import com.hivemq.client.mqtt.datatypes.MqttQos;
import com.hivemq.client.mqtt.mqtt5.Mqtt5AsyncClient;
import com.hivemq.client.mqtt.mqtt5.Mqtt5Client;
import com.hivemq.client.mqtt.mqtt5.lifecycle.Mqtt5ClientDisconnectedContext;

import jakarta.annotation.PreDestroy;
import tools.jackson.databind.json.JsonMapper;
import pt.ua.tqs.mober.fleet.FleetTelemetry;
import pt.ua.tqs.mober.fleet.TelemetryReading;
import pt.ua.tqs.mober.fleet.VehicleSync;

/**
 * Adaptador MQTT: o único sítio que conhece o broker e o formato das mensagens do simulador. Subscreve a telemetria
 * de todas as bicicletas e entrega cada leitura válida a {@link FleetTelemetry}.
 *
 * <p>Liga-se em segundo plano e volta a ligar-se sozinho (de 1 s até 2 min entre tentativas): o backend arranca e
 * serve pedidos mesmo com o broker em baixo. A subscrição é refeita em cada ligação.
 */
@Component
@ConditionalOnProperty(prefix = "mober.telemetry.mqtt", name = "host")
class MqttTelemetryAdapter implements BrokerConnection {

	private static final Logger LOG = LoggerFactory.getLogger(MqttTelemetryAdapter.class);

	private final TelemetryProperties properties;
	private final TelemetryMessageParser parser;
	private final FleetTelemetry telemetry;
	private final VehicleSync sync;
	private final Mqtt5AsyncClient client;

	MqttTelemetryAdapter(TelemetryProperties properties, JsonMapper json, FleetTelemetry telemetry, VehicleSync sync) {
		this.properties = properties;
		this.parser = new TelemetryMessageParser(json);
		this.telemetry = telemetry;
		this.sync = sync;
		this.client = Mqtt5Client.builder()
				.identifier(properties.clientId() != null ? properties.clientId() : "mober-backend-" + UUID.randomUUID())
				.serverHost(properties.host())
				.serverPort(properties.port())
				.automaticReconnectWithDefaultConfig()
				.addConnectedListener(context -> subscribe())
				// Sem isto o cliente voltava também a subscrever sozinho e cada leitura chegava em duplicado
				.addDisconnectedListener(context -> ((Mqtt5ClientDisconnectedContext) context)
						.getReconnector()
						.resubscribeIfSessionExpired(false))
				.buildAsync();
	}

	@EventListener(ApplicationReadyEvent.class)
	void connect() {
		LOG.info("A ligar ao broker de telemetria {}:{}", properties.host(), properties.port());
		client.connect().exceptionally(error -> {
			LOG.warn("Broker de telemetria indisponível ({}); a tentar de novo", error.getMessage());
			return null;
		});
	}

	@Override
	public boolean isConnected() {
		return client.getState().isConnected();
	}

	@PreDestroy
	void disconnect() {
		client.disconnect();
	}

	private void subscribe() {
		client.subscribeWith()
				.topicFilter(properties.topic())
				.qos(MqttQos.AT_MOST_ONCE)
				.callback(message -> onMessage(message.getTopic().toString(), message.getPayloadAsBytes()))
				.send()
				.whenComplete((ack, error) -> {
					if (error != null) {
						LOG.error("Não foi possível subscrever {}: {}", properties.topic(), error.getMessage());
					} else {
						LOG.info("A receber telemetria de {}", properties.topic());
					}
				});
	}

	/** Nunca lança exceções: uma exceção na thread do cliente MQTT podia parar a subscrição. */
	void onMessage(String topic, byte[] payload) {
		if (topic == null || payload == null) {
			LOG.warn("Mensagem de telemetria inválida ignorada");
			return;
		}
		try {
			parser.parse(topic, new String(payload, StandardCharsets.UTF_8)).ifPresentOrElse(
					this::apply,
					() -> LOG.warn("Mensagem de telemetria inválida ignorada"));
		} catch (RuntimeException e) {
			LOG.error("Erro ao aplicar uma leitura de telemetria", e);
		}
	}

	private void apply(TelemetryReading reading) {
		if (telemetry.record(reading)) {
			sync.reconcile(reading);
		} else {
			LOG.debug("Leitura de {} ignorada (bicicleta desconhecida, leitura antiga ou com data no futuro)",
					reading.fleetId());
		}
	}
}
