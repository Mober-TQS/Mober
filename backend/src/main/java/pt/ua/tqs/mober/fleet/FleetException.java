package pt.ua.tqs.mober.fleet;

/**
 * Regra de inventário violada. O serviço só conhece estas exceções; a tradução para HTTP é feita
 * em {@link FleetExceptionHandler}.
 */
public abstract sealed class FleetException extends RuntimeException {

	private FleetException(String message) {
		super(message);
	}

	private FleetException(String message, Throwable cause) {
		super(message, cause);
	}

	/** Hub ou bicicleta inexistente. */
	public static final class NotFound extends FleetException {
		NotFound(String message) {
			super(message);
		}
	}

	/** Identificador de hub ou de bicicleta, ou nome de hub, já usado (BR-INV-01, BR-INV-02). */
	public static final class Duplicate extends FleetException {
		Duplicate(String message) {
			super(message);
		}

		Duplicate(String message, Throwable cause) {
			super(message, cause);
		}
	}

	/** Pedido incompleto ou que pede um estado que o administrador não pode pedir (BR-INV-06, BR-INV-10). */
	public static final class InvalidRequest extends FleetException {
		InvalidRequest(String message) {
			super(message);
		}
	}

	/** Hub sem vagas livres (BR-INV-04). */
	public static final class HubFull extends FleetException {
		HubFull(String message) {
			super(message);
		}
	}

	/** Hub inativo: não recebe bicicletas (BR-INV-03). */
	public static final class HubInactive extends FleetException {
		HubInactive(String message) {
			super(message);
		}
	}

	/** Impedimento por avaria por resolver (BR-INV-06). */
	public static final class FaultBlocked extends FleetException {
		FaultBlocked(String message) {
			super(message);
		}
	}

	/** Transição que não existe no ciclo de vida da bicicleta. */
	public static final class InvalidTransition extends FleetException {
		InvalidTransition(String message) {
			super(message);
		}
	}

	/** Transição que existe no ciclo de vida, mas é feita por outro fluxo e não pelo pedido administrativo. */
	public static final class TransitionOfAnotherFlow extends FleetException {
		TransitionOfAnotherFlow(String message) {
			super(message);
		}
	}

	/** Bicicleta que não está {@code DISPONIVEL}: não se move nem se lhe regista a bateria (BR-INV-11, BR-INV-12). */
	public static final class NotAvailable extends FleetException {
		NotAvailable(String message) {
			super(message);
		}
	}

	/** O hub de origem indicado no pedido não é onde a bicicleta está (BR-INV-11). */
	public static final class LocationMismatch extends FleetException {
		LocationMismatch(String message) {
			super(message);
		}
	}
}
