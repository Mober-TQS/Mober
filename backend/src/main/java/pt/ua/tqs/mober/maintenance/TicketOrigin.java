package pt.ua.tqs.mober.maintenance;

/** Como nasceu o ticket. Por agora só {@link #MANUAL}; as outras são da US-EST-08 e da ingestão de telemetria. */
public enum TicketOrigin {
	MANUAL, REPORTE, TELEMETRIA
}
