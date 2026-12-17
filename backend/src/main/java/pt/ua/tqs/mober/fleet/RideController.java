package pt.ua.tqs.mober.fleet;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import pt.ua.tqs.mober.OpenApiConfig;

/** Levantamento da bicicleta reservada (US-EST-08) e devolução/fecho (US-EST-03). */
@Tag(name = "Viagens", description = "Levantamento da bicicleta reservada, viagem em curso e devolução (COURIER)")
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
@RestController
@RequestMapping("/api/rides")
class RideController {

	record ReturnRequest(@NotBlank String hubId) { }

	private final RideService rides;
	private final RideReturnService returnService;
	private final RideLockService rideLocks;
	private final RideHistoryService rideHistory;

	RideController(RideService rides, RideReturnService returnService, RideLockService rideLocks,
			RideHistoryService rideHistory) {
		this.rides = rides;
		this.returnService = returnService;
		this.rideLocks = rideLocks;
		this.rideHistory = rideHistory;
	}

	@GetMapping("/me")
	@Operation(summary = "Consultar o histórico de viagens concluídas do estafeta")
	List<RideHistoryService.CompletedRideView> history(@AuthenticationPrincipal Jwt jwt) {
		return rideHistory.historyForUser(Long.valueOf(jwt.getSubject()));
	}

	/** Não leva corpo: levanta a bicicleta da reserva ativa de quem faz o pedido. */
	@PostMapping
	@Operation(summary = "Levantar a bicicleta da reserva ativa",
			description = "Usa o mesmo fluxo com caução e MQTT. Se devolver 202, consulta a tentativa pelo requestId.")
	ResponseEntity<?> pickUp(@AuthenticationPrincipal Jwt jwt) {
		var result = rides.pickUp(Long.valueOf(jwt.getSubject()));
		if (result.ride() != null) return ResponseEntity.status(HttpStatus.CREATED).body(result.ride());
		return ResponseEntity.accepted().body(result.attempt());
	}

	/** Não leva corpo: bloqueia temporariamente a bicicleta da viagem ativa durante uma paragem curta. */
	@PostMapping("/me/lock")
	@Operation(summary = "Bloquear temporariamente a bicicleta em viagem",
			description = "Envia comando MQTT de bloqueio mantendo a utilização ativa (US-EST-04).")
	ResponseEntity<RideLockService.RideLockView> lock(@AuthenticationPrincipal Jwt jwt) {
		return ResponseEntity.ok(rideLocks.lock(Long.valueOf(jwt.getSubject())));
	}

	/** Não leva corpo: desbloqueia a bicicleta da viagem ativa após uma paragem curta. */
	@PostMapping("/me/unlock")
	@Operation(summary = "Desbloquear a bicicleta em viagem",
			description = "Envia comando MQTT de desbloqueio se a bateria for superior a 5% (SLO-06).")
	ResponseEntity<RideLockService.RideLockView> unlock(@AuthenticationPrincipal Jwt jwt) {
		return ResponseEntity.ok(rideLocks.unlock(Long.valueOf(jwt.getSubject())));
	}

	@ExceptionHandler(RideNotFound.class)
	ResponseEntity<ProblemDetail> notFound(RideNotFound exception) {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, exception.getMessage());
		problem.setProperty("code", exception.code());
		return ResponseEntity.status(HttpStatus.NOT_FOUND).body(problem);
	}

	@PostMapping("/me/return")
	@Operation(summary = "Devolver a bicicleta num hub e fechar a utilização",
			description = "Calcula distância, custo final e liberta a caução se o pagamento for bem-sucedido.")
	RideReturnSummaryView returnRide(@AuthenticationPrincipal Jwt jwt,
									 @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
									 @Valid @RequestBody ReturnRequest request) {
		return returnService.returnRide(Long.valueOf(jwt.getSubject()), request.hubId(), idempotencyKey);
	}

	@PostMapping("/me/payment/retry")
	@Operation(summary = "Repetir o pagamento pendente da última viagem")
	RideReturnSummaryView retryPayment(@AuthenticationPrincipal Jwt jwt,
									   @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey) {
		return returnService.retryPayment(Long.valueOf(jwt.getSubject()), idempotencyKey);
	}


	@ExceptionHandler(RideConflict.class)
	ResponseEntity<ProblemDetail> conflict(RideConflict exception) {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, exception.getMessage());
		problem.setProperty("code", exception.code());
		return ResponseEntity.status(HttpStatus.CONFLICT).body(problem);
	}

	/** Erros de pedido ou de estado com o código HTTP já escolhido pelo serviço (400, 401, 404) em RFC 9457. */
	@ExceptionHandler(ResponseStatusException.class)
	ResponseEntity<ProblemDetail> status(ResponseStatusException exception) {
		return ResponseEntity.status(exception.getStatusCode()).body(exception.getBody());
	}
}
