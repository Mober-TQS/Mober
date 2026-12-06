package pt.ua.tqs.mober.fleet;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Traduz as regras de inventário violadas para respostas HTTP (RFC 9457) nos controladores da frota. */
@RestControllerAdvice(assignableTypes = { HubController.class, BicycleController.class })
class FleetExceptionHandler {

	@ExceptionHandler(FleetException.class)
	ResponseEntity<ProblemDetail> handle(FleetException exception) {
		HttpStatus status = statusOf(exception);
		return ResponseEntity.status(status).body(ProblemDetail.forStatusAndDetail(status, exception.getMessage()));
	}

	static HttpStatus statusOf(FleetException exception) {
		return switch (exception) {
			case FleetException.NotFound e -> HttpStatus.NOT_FOUND;
			case FleetException.InvalidRequest e -> HttpStatus.BAD_REQUEST;
			case FleetException.Duplicate e -> HttpStatus.CONFLICT;
			case FleetException.HubFull e -> HttpStatus.CONFLICT;
			case FleetException.HubInactive e -> HttpStatus.CONFLICT;
			case FleetException.FaultBlocked e -> HttpStatus.CONFLICT;
			case FleetException.InvalidTransition e -> HttpStatus.CONFLICT;
			case FleetException.TransitionOfAnotherFlow e -> HttpStatus.CONFLICT;
			case FleetException.NotAvailable e -> HttpStatus.CONFLICT;
			case FleetException.LocationMismatch e -> HttpStatus.CONFLICT;
		};
	}
}
