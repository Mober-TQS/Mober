package pt.ua.tqs.mober.fleet;

import java.math.BigDecimal;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;

@RestController
@RequestMapping("/api/reservations")
class ReservationController {
    record CreateRequest(@NotBlank String bicycleFleetId,
                         @Positive BigDecimal expectedPricePerKm,
                         @Positive BigDecimal expectedDepositAmount) { }
    private final ReservationService service;
    private final ReservationExpiration expiration;

    ReservationController(ReservationService service, ReservationExpiration expiration) {
        this.service = service;
        this.expiration = expiration;
    }

    @PostMapping
    ResponseEntity<ReservationService.ReservationView> create(@AuthenticationPrincipal Jwt jwt,
                                                               @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
                                                               @Valid @RequestBody CreateRequest request) {
        expiration.expireDue();
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(service.create(Long.valueOf(jwt.getSubject()), request.bicycleFleetId(), idempotencyKey,
                        request.expectedDepositAmount(), request.expectedPricePerKm()));
    }

    @GetMapping("/me/active")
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
