package pt.ua.tqs.mober.telemetry;

/**
 * Estado da ligação ao broker MQTT da telemetria, para o painel do administrador (BR-DASH-05). Só existe um bean
 * quando a ligação está configurada ({@code mober.telemetry.mqtt.host}); sem ele, o broker está desativado.
 */
public interface BrokerConnection {

	boolean isConnected();
}
