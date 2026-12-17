package pt.ua.tqs.mober.fleet;

import io.swagger.v3.oas.annotations.media.Schema;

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
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import pt.ua.tqs.mober.OpenApiConfig;

/** Viagem em curso, histórico e devolução/fecho (US-EST-03). O levantamento está em {@link PickupController}. */
@Tag(name = RideController.TAG, description = "Levantamento, viagem em curso, histórico e devolução (COURIER)")
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
@RestController
@RequestMapping("/api/rides")
class RideController {

	static final String TAG = "Viagens";

	@Schema(description = "Devolução")
	record ReturnRequest(
			@Schema(description = "Identificador do hub onde a bicicleta é devolvida") @NotBlank String hubId) { }

	private final RideReturnService returnService;
	private final RideLockService rideLocks;
	private final RideHistoryService rideHistory;

	RideController(RideReturnService returnService, RideLockService rideLocks, RideHistoryService rideHistory) {
		this.returnService = returnService;
		this.rideLocks = rideLocks;
		this.rideHistory = rideHistory;
	}

	@GetMapping("/me")
	@Operation(summary = "Consultar o histórico de viagens concluídas do estafeta",
			description = "Da mais recente para a mais antiga, com o custo, o pagamento e a caução de cada uma.")
	@ApiResponse(responseCode = "200", description = "Viagens concluídas do estafeta da sessão.")
	List<RideHistoryService.CompletedRideView> history(@AuthenticationPrincipal Jwt jwt) {
		return rideHistory.historyForUser(Long.valueOf(jwt.getSubject()));
	}

	/** Não leva corpo: bloqueia temporariamente a bicicleta da viagem ativa durante uma paragem curta. */
	@PostMapping("/me/lock")
	@Operation(summary = "Bloquear temporariamente a bicicleta em viagem",
			description = "Envia comando MQTT de bloqueio mantendo a utilização ativa (US-EST-04).")
	@ApiResponse(responseCode = "200", description = "Bicicleta bloqueada.")
	@ApiResponse(responseCode = "404", description = "Sem viagem ativa (ACTIVE_RIDE_NOT_FOUND).")
	@ApiResponse(responseCode = "409", description = "Bloqueio recusado pela bicicleta ou estado inválido (LOCK_FAILED, INVALID_BICYCLE_STATE).")
	ResponseEntity<RideLockService.RideLockView> lock(@AuthenticationPrincipal Jwt jwt) {
		return ResponseEntity.ok(rideLocks.lock(Long.valueOf(jwt.getSubject())));
	}

	/** Não leva corpo: desbloqueia a bicicleta da viagem ativa após uma paragem curta. */
	@PostMapping("/me/unlock")
	@Operation(summary = "Desbloquear a bicicleta em viagem",
			description = "Envia comando MQTT de desbloqueio se a bateria for superior a 5% (SLO-06).")
	@ApiResponse(responseCode = "200", description = "Bicicleta desbloqueada.")
	@ApiResponse(responseCode = "404", description = "Sem viagem ativa (ACTIVE_RIDE_NOT_FOUND).")
	@ApiResponse(responseCode = "409", description = "Bateria crítica, avaria ou desbloqueio recusado (CRITICAL_BATTERY, VEHICLE_FAULT, UNLOCK_FAILED).")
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
			description = "Calcula distância, custo final e liberta a caução se o pagamento for bem-sucedido. "
					+ "Reutiliza o Idempotency-Key para repetir o pedido sem cobrar duas vezes.")
	@ApiResponse(responseCode = "200", description = "Viagem fechada, com o resumo do pagamento.")
	@ApiResponse(responseCode = "400", description = "Pedido inválido.")
	@ApiResponse(responseCode = "404", description = "Sem viagem ativa ou hub de destino inexistente.")
	@ApiResponse(responseCode = "409", description = "Hub inativo ou cheio, ou chave de idempotência de outro utilizador.")
	RideReturnSummaryView returnRide(@AuthenticationPrincipal Jwt jwt,
									 @Parameter(description = "Chave opcional, até 121 caracteres; repetir o pedido com a mesma chave não cobra duas vezes")
									 @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
									 @Valid @RequestBody ReturnRequest request) {
		return returnService.returnRide(Long.valueOf(jwt.getSubject()), request.hubId(), idempotencyKey);
	}

	@PostMapping("/me/payment/retry")
	@Operation(summary = "Repetir o pagamento pendente da última viagem",
			description = "Volta a cobrar a viagem mais recente cuja cobrança falhou e, se resultar, liberta a caução.")
	@ApiResponse(responseCode = "200", description = "Resumo do pagamento após a nova tentativa.")
	@ApiResponse(responseCode = "404", description = "Não existe nenhum pagamento pendente.")
	@ApiResponse(responseCode = "409", description = "Chave de idempotência de outro utilizador.")
	RideReturnSummaryView retryPayment(@AuthenticationPrincipal Jwt jwt,
									   @Parameter(description = "Chave opcional, até 121 caracteres; repetir o pedido com a mesma chave não cobra duas vezes")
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
