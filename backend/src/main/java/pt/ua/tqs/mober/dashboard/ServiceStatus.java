package pt.ua.tqs.mober.dashboard;

/** Estado de um serviço da plataforma no painel (BR-DASH-05). */
public enum ServiceStatus {
	UP, DOWN,
	/** A ligação não está configurada (broker MQTT sem {@code mober.telemetry.mqtt.host}). */
	DESATIVADO
}
