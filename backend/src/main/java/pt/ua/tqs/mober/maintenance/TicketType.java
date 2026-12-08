package pt.ua.tqs.mober.maintenance;

public enum TicketType {
	AVARIA, ACIDENTE, REVISAO_PREVENTIVA, RECOLHA_NAO_DEVOLVIDA;

	/** Uma bicicleta com este tipo de problema não pode ser usada até o ticket ser concluído. */
	boolean blocksBicycle() {
		return this == AVARIA || this == ACIDENTE;
	}
}
