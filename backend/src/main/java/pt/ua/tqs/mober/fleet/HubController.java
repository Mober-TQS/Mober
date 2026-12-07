package pt.ua.tqs.mober.fleet;

import java.math.BigDecimal;
import java.net.URI;
import java.util.List;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import pt.ua.tqs.mober.OpenApiConfig;
import pt.ua.tqs.mober.fleet.FleetService.HubView;

/** Registo e consulta de hubs (US-ADM-01). As permissões por rota estão em {@code SecurityConfig}. */
@Tag(name = "Hubs", description = "Registo (ADMIN) e consulta (ADMIN e OPERATOR) de hubs")
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
@RestController
@RequestMapping("/api/hubs")
class HubController {

	/** Compatível com os tópicos MQTT do simulador: sem '/', '+' ou '#'. */
	static final String IDENTIFIER_PATTERN = "[A-Za-z0-9_-]{1,64}";

	record NewHub(
			@NotBlank @Pattern(regexp = IDENTIFIER_PATTERN) String identifier,
			@NotBlank @Size(max = 100) String name,
			@NotNull @DecimalMin("-90") @DecimalMax("90") BigDecimal latitude,
			@NotNull @DecimalMin("-180") @DecimalMax("180") BigDecimal longitude,
			@NotNull @Min(1) Integer capacity) {
	}

	private final FleetService fleet;

	HubController(FleetService fleet) {
		this.fleet = fleet;
	}

	@PostMapping
	ResponseEntity<HubView> create(@Valid @RequestBody NewHub request) {
		HubView hub = fleet.createHub(request.identifier(), request.name(), request.latitude(),
				request.longitude(), request.capacity());
		return ResponseEntity.created(URI.create("/api/hubs/" + hub.identifier())).body(hub);
	}

	@GetMapping
	List<HubView> list() {
		return fleet.listHubs();
	}

	@GetMapping("/{identifier}")
	HubView get(@PathVariable String identifier) {
		return fleet.getHub(identifier);
	}
}
