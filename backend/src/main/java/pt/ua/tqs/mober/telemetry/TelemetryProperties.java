package pt.ua.tqs.mober.telemetry;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Ligação ao broker MQTT da telemetria ({@code mober.telemetry.mqtt.*}). Sem {@code host} o adaptador não arranca:
 * os testes e quem corre o backend sozinho não precisam de broker.
 *
 * @param host  máquina do broker (no docker-compose, {@code broker})
 * @param port  porta do broker
 * @param topic filtro dos tópicos de telemetria do contrato do simulador
 * @param eventsTopic filtro dos tópicos de eventos do mesmo contrato
 * @param clientId identificador do backend no broker; se faltar é gerado um aleatório
 */
@ConfigurationProperties("mober.telemetry.mqtt")
public record TelemetryProperties(String host, @DefaultValue("1883") int port,
		@DefaultValue("fleet/+/vehicles/+/telemetry") String topic,
		@DefaultValue("fleet/+/vehicles/+/events") String eventsTopic, String clientId) {
}
