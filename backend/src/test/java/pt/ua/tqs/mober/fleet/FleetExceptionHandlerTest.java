package pt.ua.tqs.mober.fleet;

import java.util.stream.Stream;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/** Os códigos HTTP da API da frota não dependem do serviço: são decididos aqui. */
class FleetExceptionHandlerTest {

	private final FleetExceptionHandler handler = new FleetExceptionHandler();

	static Stream<Arguments> exceptions() {
		return Stream.of(
				arguments(new FleetException.NotFound("Hub não encontrado"), HttpStatus.NOT_FOUND),
				arguments(new FleetException.InvalidRequest("Falta o hub"), HttpStatus.BAD_REQUEST),
				arguments(new FleetException.Duplicate("Duplicado"), HttpStatus.CONFLICT),
				arguments(new FleetException.HubFull("Cheio"), HttpStatus.CONFLICT),
				arguments(new FleetException.HubInactive("Inativo"), HttpStatus.CONFLICT),
				arguments(new FleetException.FaultBlocked("Avaria"), HttpStatus.CONFLICT),
				arguments(new FleetException.InvalidTransition("Inválida"), HttpStatus.CONFLICT),
				arguments(new FleetException.TransitionOfAnotherFlow("Outro fluxo"), HttpStatus.CONFLICT));
	}

	@ParameterizedTest(name = "{0} -> {1}")
	@MethodSource("exceptions")
	void mapsEachRuleToItsStatusWithTheReasonAsDetail(FleetException exception, HttpStatus expected) {
		ResponseEntity<ProblemDetail> response = handler.handle(exception);

		assertThat(response.getStatusCode()).isEqualTo(expected);
		assertThat(response.getBody()).isNotNull();
		assertThat(response.getBody().getStatus()).isEqualTo(expected.value());
		assertThat(response.getBody().getDetail()).isEqualTo(exception.getMessage());
	}
}
