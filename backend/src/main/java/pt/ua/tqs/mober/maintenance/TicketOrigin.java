package pt.ua.tqs.mober.maintenance;

/**
 * Como nasceu o ticket: {@link #MANUAL}, pelo administrador; {@link #REPORTE}, por um estafeta (US-EST-08); ou
 * {@link #TELEMETRIA}, por uma avaria comunicada pela própria bicicleta (SCRUM-300).
 */
public enum TicketOrigin {
	MANUAL, REPORTE, TELEMETRIA
}
