package pt.ua.tqs.mober.fleet;

import java.math.BigDecimal;
import java.util.UUID;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import pt.ua.tqs.mober.OpenApiConfig;

@RestController
@RequestMapping("/api/rides/pickups")
class PickupController {
    record StartRequest(@NotNull UUID requestId, @NotBlank @Size(max = 64) String bicycleFleetId,
                        @Positive BigDecimal expectedPricePerKm, @Positive BigDecimal expectedDepositAmount) { }
    private final PickupRequestService service;

    PickupController(PickupRequestService service) { this.service = service; }

    @PostMapping
    @ApiResponse(responseCode = "200", description = "STARTED, REJECTED ou MANUAL_REVIEW.")
    @ApiResponse(responseCode = "202", description = "Resultado pendente; consultar novamente pelo requestId.")
    @ApiResponse(responseCode = "400", description = "Pedido inválido.")
    @ApiResponse(responseCode = "404", description = "Bicicleta inexistente.")
    @ApiResponse(responseCode = "409", description = "Bicicleta ou utilização em conflito, ou tarifas alteradas (PRICE_CHANGED).")
    @Operation(summary = "Iniciar o levantamento de uma bicicleta",
            description = "Reutiliza o mesmo requestId para repetir o pedido. PENDING indica que o resultado ainda não é conhecido. MANUAL_REVIEW indica que a bicicleta tem de ser verificada no posto.",
            security = @SecurityRequirement(name = OpenApiConfig.BEARER_AUTH))
    ResponseEntity<PickupRequestService.View> start(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody StartRequest request) {
        return response(service.start(request.requestId(), Long.valueOf(jwt.getSubject()), request.bicycleFleetId(),
                request.expectedDepositAmount(), request.expectedPricePerKm()));
    }

    @GetMapping("/{requestId}")
    @ApiResponse(responseCode = "200", description = "STARTED, REJECTED ou MANUAL_REVIEW.")
    @ApiResponse(responseCode = "202", description = "Levantamento pendente.")
    @ApiResponse(responseCode = "404", description = "Tentativa inexistente ou pertencente a outro utilizador.")
    @Operation(summary = "Consultar uma tentativa de levantamento própria",
            security = @SecurityRequirement(name = OpenApiConfig.BEARER_AUTH))
    ResponseEntity<PickupRequestService.View> status(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID requestId) {
        return response(service.status(requestId, Long.valueOf(jwt.getSubject())));
    }

    private ResponseEntity<PickupRequestService.View> response(PickupRequestService.View view) {
        return ResponseEntity.status(view.outcome() == PickupRequestService.Outcome.PENDING ? HttpStatus.ACCEPTED : HttpStatus.OK).body(view);
    }

    @ExceptionHandler(PickupRequestService.InvalidPickup.class)
    ResponseEntity<ProblemDetail> invalid(PickupRequestService.InvalidPickup ex) { return problem(HttpStatus.BAD_REQUEST, ex.getMessage()); }
    @ExceptionHandler(PickupRequestService.PickupConflict.class)
    ResponseEntity<ProblemDetail> conflict(PickupRequestService.PickupConflict ex) { return problem(HttpStatus.CONFLICT, ex.getMessage()); }
    @ExceptionHandler(PickupRequestService.PickupNotFound.class)
    ResponseEntity<ProblemDetail> notFound(PickupRequestService.PickupNotFound ex) { return problem(HttpStatus.NOT_FOUND, ex.getMessage()); }
    private ResponseEntity<ProblemDetail> problem(HttpStatus status, String detail) {
        return ResponseEntity.status(status).body(ProblemDetail.forStatusAndDetail(status, detail));
    }
}
