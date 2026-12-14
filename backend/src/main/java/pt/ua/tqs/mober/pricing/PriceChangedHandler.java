package pt.ua.tqs.mober.pricing;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Vale para todos os controladores: a reserva e o levantamento recusam da mesma forma (BR-ADM04-06). */
@RestControllerAdvice
class PriceChangedHandler {

	@ExceptionHandler(PriceChanged.class)
	ProblemDetail changed(PriceChanged exception) {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, exception.getMessage());
		problem.setProperty("code", "PRICE_CHANGED");
		return problem;
	}
}
