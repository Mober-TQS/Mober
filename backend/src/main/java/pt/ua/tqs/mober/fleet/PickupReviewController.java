package pt.ua.tqs.mober.fleet;

import java.util.List;
import java.util.UUID;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import pt.ua.tqs.mober.OpenApiConfig;

/** Resolução dos levantamentos cujo desbloqueio ficou incerto (MANUAL_REVIEW) depois de verificar a bicicleta no posto. */
@Tag(name = "Revisão de levantamentos",
        description = "Levantamentos com desbloqueio incerto que esperam verificação no posto (ADMIN e OPERATOR)")
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
@RestController
@RequestMapping("/api/pickup-reviews")
class PickupReviewController {
    private static final Logger log = LoggerFactory.getLogger(PickupReviewController.class);
    private final PickupCompensationService compensation;

    PickupReviewController(PickupCompensationService compensation) {
        this.compensation = compensation;
    }

    @GetMapping
    @Operation(summary = "Listar os levantamentos que esperam verificação no posto",
            description = "Do mais antigo para o mais recente. Cada um mantém a bicicleta presa até ser resolvido, por isso há no máximo um por bicicleta e a lista nunca excede a frota.")
    @ApiResponse(responseCode = "200", description = "Levantamentos por verificar; lista vazia se não houver.")
    List<PickupCompensationService.PendingReview> pending() {
        return compensation.pendingReviews();
    }

    @PostMapping("/{requestId}/confirm-secured")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Resolver levantamento após verificar o bloqueio no local",
            description = "Confirma que a bicicleta está no posto de levantamento e fisicamente bloqueada. Só então liberta a bicicleta e a caução.")
    @ApiResponse(responseCode = "204", description = "Bicicleta e caução libertadas.")
    @ApiResponse(responseCode = "404", description = "Tentativa de levantamento inexistente.")
    @ApiResponse(responseCode = "409", description = "O levantamento não aguarda revisão manual.")
    void confirmSecured(@Parameter(description = "Referência do pedido de levantamento") @PathVariable UUID requestId, @AuthenticationPrincipal Jwt jwt) {
        compensation.confirmSecured(requestId);
        log.info("Bloqueio da bicicleta confirmado para a tentativa {} pelo utilizador {}", requestId, jwt.getSubject());
    }

    @ExceptionHandler(PickupRequestService.PickupNotFound.class)
    ProblemDetail notFound(PickupRequestService.PickupNotFound ex) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, ex.getMessage());
    }

    @ExceptionHandler(PickupRequestService.PickupConflict.class)
    ProblemDetail conflict(PickupRequestService.PickupConflict ex) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, ex.getMessage());
    }
}
