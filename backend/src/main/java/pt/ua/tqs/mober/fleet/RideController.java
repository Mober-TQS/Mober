package pt.ua.tqs.mober.fleet;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import pt.ua.tqs.mober.OpenApiConfig;

/** Levantamento da bicicleta reservada (US-EST-08). */
@Tag(name = "Viagens", description = "Levantamento da bicicleta reservada e viagem em curso (COURIER)")
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
@RestController
@RequestMapping("/api/rides")
class RideController {

	private final RideService rides;

	RideController(RideService rides) {
		this.rides = rides;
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


	@ExceptionHandler(RideConflict.class)
	ResponseEntity<ProblemDetail> conflict(RideConflict exception) {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, exception.getMessage());
		problem.setProperty("code", exception.code());
		return ResponseEntity.status(HttpStatus.CONFLICT).body(problem);
	}
}
