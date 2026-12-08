package pt.ua.tqs.mober.fleet;

class ReservationConflict extends RuntimeException {
    private final String code;

    ReservationConflict(String code, String message) {
        super(message);
        this.code = code;
    }

    String code() { return code; }
}
