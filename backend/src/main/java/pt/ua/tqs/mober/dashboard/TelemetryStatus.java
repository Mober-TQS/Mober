package pt.ua.tqs.mober.dashboard;

/** Estado global da telemetria no painel (BR-DASH-04). */
public enum TelemetryStatus {
	OK, DEGRADADO, FALHA;

	/**
	 * @param broker estado do broker MQTT; tudo o que não é {@code UP} (incluindo {@code DESATIVADO}) é falha
	 * @param staleBicycles bicicletas ativas sem sinal
	 * @param activeBicycles bicicletas da frota ativa (sem as {@code RETIRADA})
	 */
	static TelemetryStatus of(ServiceStatus broker, long staleBicycles, long activeBicycles) {
		if (broker != ServiceStatus.UP) {
			return FALHA;
		}
		if (staleBicycles == 0) {
			return OK; // inclui a frota ativa vazia
		}
		return staleBicycles >= activeBicycles ? FALHA : DEGRADADO;
	}
}
