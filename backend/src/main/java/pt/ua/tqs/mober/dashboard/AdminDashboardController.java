package pt.ua.tqs.mober.dashboard;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import pt.ua.tqs.mober.OpenApiConfig;

@RestController
@Tag(name = "Painel do administrador", description = "Indicadores da frota, da plataforma e dos tickets (ADMIN)")
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
class AdminDashboardController {

	private final AdminDashboardService dashboard;

	AdminDashboardController(AdminDashboardService dashboard) {
		this.dashboard = dashboard;
	}

	@GetMapping("/api/admin/dashboard")
	@Operation(summary = "Disponibilidade da frota, estado da plataforma e taxa de resolução de tickets",
			description = "Calculado no momento do pedido; só lê.")
	@ApiResponse(responseCode = "200", description = "Indicadores atuais.")
	AdminDashboardService.Dashboard get() {
		return dashboard.snapshot();
	}
}
