package pt.ua.tqs.mober.fleet;

import java.util.UUID;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import pt.ua.tqs.mober.OpenApiConfig;

@RestController
@RequestMapping("/api/pickup-reviews")
class PickupReviewController {
    private static final Logger log = LoggerFactory.getLogger(PickupReviewController.class);
    private final PickupCompensationService compensation;

    PickupReviewController(PickupCompensationService compensation) {
        this.compensation = compensation;
    }

    @PostMapping("/{requestId}/confirm-secured")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Resolver levantamento após verificar o bloqueio no local",
            description = "Confirma que a bicicleta está no posto de levantamento e fisicamente bloqueada. Só então liberta a bicicleta e a caução.",
            security = @SecurityRequirement(name = OpenApiConfig.BEARER_AUTH))
    void confirmSecured(@PathVariable UUID requestId, @AuthenticationPrincipal Jwt jwt) {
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
