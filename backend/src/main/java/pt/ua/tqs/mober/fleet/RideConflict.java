package pt.ua.tqs.mober.fleet;

/** Levantamento incompatível com o estado atual; o código permite à interface distinguir os casos. */
class RideConflict extends RuntimeException {

	private final String code;

	RideConflict(String code, String message) {
		super(message);
		this.code = code;
	}

	String code() {
		return code;
	}
}
