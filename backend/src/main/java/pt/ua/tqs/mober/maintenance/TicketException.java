package pt.ua.tqs.mober.maintenance;

/** Regra dos tickets violada; a tradução para HTTP é feita em {@link TicketExceptionHandler}. */
public abstract sealed class TicketException extends RuntimeException {

	private TicketException(String message) {
		super(message);
	}

	/** Ticket, bicicleta ou operador inexistente. */
	public static final class NotFound extends TicketException {
		NotFound(String message) {
			super(message);
		}
	}

	/** Pedido que nunca é válido, qualquer que seja o estado dos dados. */
	public static final class InvalidRequest extends TicketException {
		InvalidRequest(String message) {
			super(message);
		}
	}

	/** Pedido incompatível com o estado atual da bicicleta, do ticket ou do operador. */
	public static final class Conflict extends TicketException {
		Conflict(String message) {
			super(message);
		}
	}
}
