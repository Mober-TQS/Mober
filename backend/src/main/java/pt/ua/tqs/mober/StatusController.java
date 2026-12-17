package pt.ua.tqs.mober;

import java.util.Map;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;

@Tag(name = "Estado da plataforma", description = "Verificação pública de que o backend está a responder")
@RestController
public class StatusController {

	@GetMapping("/api/status")
	@Operation(summary = "Confirmar que o backend está a responder",
			description = "Rota pública usada pelo healthcheck e pelo smoke test do deploy.")
	@ApiResponse(responseCode = "200", description = "O backend está a responder.")
	public Map<String, String> status() {
		return Map.of("status", "ok");
	}
}
