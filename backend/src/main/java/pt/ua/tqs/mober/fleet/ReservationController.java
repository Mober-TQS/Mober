package pt.ua.tqs.mober.fleet;

import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import pt.ua.tqs.mober.OpenApiConfig;

@Tag(name = "Reservas", description = "Reserva de uma bicicleta por 30 minutos (COURIER)")
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
@RestController
@RequestMapping("/api/reservations")
class ReservationController {
    @Schema(name = "ReservationRequest", description = "Pedido de reserva")
    record CreateRequest(
            @Schema(description = "Bicicleta a reservar") @NotBlank String bicycleFleetId,
            @Schema(description = "Preço por quilómetro que o estafeta viu; a reserva é recusada se mudou") @Positive BigDecimal expectedPricePerKm,
            @Schema(description = "Caução que o estafeta viu; a reserva é recusada se mudou") @Positive BigDecimal expectedDepositAmount) { }
    private final ReservationService service;
    private final ReservationExpiration expiration;

    ReservationController(ReservationService service, ReservationExpiration expiration) {
        this.service = service;
        this.expiration = expiration;
    }

    @PostMapping
    @Operation(summary = "Reservar uma bicicleta durante 30 minutos",
            description = "Autoriza a caução. Os valores esperados são as tarifas que o estafeta viu; se mudaram, devolve 409 PRICE_CHANGED. "
                    + "Reutiliza o Idempotency-Key para repetir o pedido sem criar outra reserva.")
    @ApiResponse(responseCode = "201", description = "Reserva criada.")
    @ApiResponse(responseCode = "400", description = "Pedido inválido.")
    @ApiResponse(responseCode = "409", description = "Já existe uma reserva ou viagem ativa, bicicleta não elegível ou tarifas alteradas.")
    ResponseEntity<ReservationService.ReservationView> create(@AuthenticationPrincipal Jwt jwt,
                                                               @Parameter(description = "Chave opcional, até 128 caracteres; repetir o pedido com a mesma chave devolve a mesma reserva") @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
                                                               @Valid @RequestBody CreateRequest request) {
        expiration.expireDue();
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(service.create(Long.valueOf(jwt.getSubject()), request.bicycleFleetId(), idempotencyKey,
                        request.expectedDepositAmount(), request.expectedPricePerKm()));
    }

    @GetMapping("/me/active")
    @Operation(summary = "Consultar a reserva ativa própria", description = "Uma reserva que entretanto expirou já não aparece.")
    @ApiResponse(responseCode = "200", description = "Reserva ativa.")
    @ApiResponse(responseCode = "204", description = "Sem reserva ativa.")
    ResponseEntity<ReservationService.ReservationView> active(@AuthenticationPrincipal Jwt jwt) {
        return service.active(Long.valueOf(jwt.getSubject())).map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.noContent().build());
    }

    @ExceptionHandler(ReservationConflict.class)
    ResponseEntity<ProblemDetail> conflict(ReservationConflict exception) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, exception.getMessage());
        problem.setProperty("code", exception.code());
        return ResponseEntity.status(HttpStatus.CONFLICT).body(problem);
    }
}
