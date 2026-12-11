package pt.ua.tqs.mober.maintenance;

/**
 * Como nasceu o ticket: {@link #MANUAL}, pelo administrador, ou {@link #REPORTE}, por um estafeta (US-EST-08).
 * {@link #TELEMETRIA} fica para a ingestão de telemetria.
 */
public enum TicketOrigin {
	MANUAL, REPORTE, TELEMETRIA
}
