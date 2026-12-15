package pt.ua.tqs.mober.fleet;

/** Viagem ativa ou bicicleta associada inexistente para a operação pedida. */
class RideNotFound extends RuntimeException {

	private final String code;

	RideNotFound(String code, String message) {
		super(message);
		this.code = code;
	}

	String code() {
		return code;
	}
}
