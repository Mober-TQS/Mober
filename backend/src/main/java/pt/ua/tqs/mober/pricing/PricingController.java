package pt.ua.tqs.mober.pricing;

import java.math.BigDecimal;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import pt.ua.tqs.mober.OpenApiConfig;

/** Consulta e alteração das tarifas (US-ADM-04). As permissões por rota estão em {@code SecurityConfig}. */
@Tag(name = "Tarifas", description = "Caução e preço por quilómetro: consulta (qualquer conta) e alteração (ADMIN)")
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
@RestController
@RequestMapping("/api/pricing")
class PricingController {

	/** Aceita números ou texto; as casas escritas mantêm-se, para {@link Pricing} recusar as que estão a mais. */
	record NewPricing(BigDecimal depositAmount, BigDecimal pricePerKm) {
	}

	private static class InvalidPricing extends RuntimeException {

		InvalidPricing(IllegalArgumentException cause) {
			super(cause.getMessage(), cause);
		}
	}

	private final PricingService pricing;

	PricingController(PricingService pricing) {
		this.pricing = pricing;
	}

	@GetMapping
	Pricing current() {
		return pricing.current();
	}

	@PutMapping
	Pricing update(@AuthenticationPrincipal Jwt jwt, @RequestBody NewPricing request) {
		return pricing.update(validated(request), Long.valueOf(jwt.getSubject()));
	}

	private static Pricing validated(NewPricing request) {
		try {
			return new Pricing(request.depositAmount(), request.pricePerKm());
		} catch (IllegalArgumentException e) {
			throw new InvalidPricing(e);
		}
	}

	@ExceptionHandler(InvalidPricing.class)
	ProblemDetail invalid(InvalidPricing exception) {
		return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, exception.getMessage());
	}

	@ExceptionHandler(HttpMessageNotReadableException.class)
	ProblemDetail unreadable() {
		return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST,
				"Pedido ilegível: envie a caução (depositAmount) e o preço por quilómetro (pricePerKm) "
						+ "como números, com ponto decimal.");
	}
}
