package pt.ua.tqs.mober.dashboard;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;


@RestController
@Tag(name = "Painel do administrador")
class AdminDashboardController {

	private final AdminDashboardService dashboard;

	AdminDashboardController(AdminDashboardService dashboard) {
		this.dashboard = dashboard;
	}

	@GetMapping("/api/admin/dashboard")
	@Operation(summary = "Disponibilidade da frota, estado da plataforma e taxa de resolução de tickets")
	AdminDashboardService.Dashboard get() {
		return dashboard.snapshot();
	}
}
