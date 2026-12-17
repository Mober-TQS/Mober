package pt.ua.tqs.mober.fleet;

import java.util.List;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import pt.ua.tqs.mober.OpenApiConfig;

@Tag(name = "Pagamentos", description = "Histórico de pagamentos e cauções (COURIER)")
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
@RestController
@RequestMapping("/api/payments")
class PaymentController {

    private final PaymentService paymentService;

    PaymentController(PaymentService paymentService) {
        this.paymentService = paymentService;
    }

    @GetMapping("/me")
    @Operation(summary = "Consultar o histórico de pagamentos e cauções do estafeta",
            description = "Do mais recente para o mais antigo. Junta os pagamentos e os movimentos da caução (autorização, libertação e captura).")
    @ApiResponse(responseCode = "200", description = "Movimentos do estafeta da sessão.")
    List<PaymentService.PaymentView> history(@AuthenticationPrincipal Jwt jwt) {
        return paymentService.historyForUser(Long.valueOf(jwt.getSubject()));
    }
}
