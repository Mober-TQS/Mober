package pt.ua.tqs.mober.maintenance;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Traduz as regras dos tickets violadas para respostas HTTP (RFC 9457). */
@RestControllerAdvice(assignableTypes = { TicketController.class, FaultReportController.class })
class TicketExceptionHandler {

	@ExceptionHandler(TicketException.class)
	ResponseEntity<ProblemDetail> handle(TicketException exception) {
		HttpStatus status = switch (exception) {
			case TicketException.NotFound e -> HttpStatus.NOT_FOUND;
			case TicketException.InvalidRequest e -> HttpStatus.BAD_REQUEST;
			case TicketException.Conflict e -> HttpStatus.CONFLICT;
		};
		return ResponseEntity.status(status).body(ProblemDetail.forStatusAndDetail(status, exception.getMessage()));
	}
}
