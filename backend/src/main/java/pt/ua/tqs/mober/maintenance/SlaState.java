package pt.ua.tqs.mober.maintenance;

/** Situação do ticket face ao prazo (BR-MAN-05). É calculada em cada leitura e nunca guardada. */
public enum SlaState {
	DENTRO_DO_PRAZO, EM_RISCO, ATRASADO,
	/** Concluído até ao prazo. */
	CUMPRIDO,
	/** Concluído depois do prazo. */
	INCUMPRIDO
}
