package pt.ua.tqs.mober.fleet;

import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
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
@Tag(name = HubController.TAG, description = "Registo (ADMIN), consulta (ADMIN e OPERATOR) e disponibilidade (qualquer conta) de hubs")
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
@RestController
@RequestMapping("/api/hubs")
class HubController {

	static final String TAG = "Hubs";

	/** Compatível com os tópicos MQTT do simulador: sem '/', '+' ou '#'. */
	static final String IDENTIFIER_PATTERN = "[A-Za-z0-9_-]{1,64}";


	@Schema(description = "Hub novo")
	record NewHub(
			@Schema(description = "Identificador: letras sem acentos, números, hífen e _, até 64 caracteres") @NotBlank @Pattern(regexp = IDENTIFIER_PATTERN) String identifier,
			@Schema(description = "Nome, até 100 caracteres") @NotBlank @Size(max = 100) String name,
			@Schema(description = "Latitude em graus decimais, de -90 a 90") @NotNull @DecimalMin("-90") @DecimalMax("90") BigDecimal latitude,
			@Schema(description = "Longitude em graus decimais, de -180 a 180") @NotNull @DecimalMin("-180") @DecimalMax("180") BigDecimal longitude,
			@Schema(description = "Número de vagas, pelo menos 1") @NotNull @Min(1) Integer capacity) {
	}

	private final FleetService fleet;

	HubController(FleetService fleet) {
		this.fleet = fleet;
	}

	@PostMapping
	@Operation(summary = "Registar um hub (ADMIN)", description = "O hub fica ativo e vazio. O identificador não pode ser alterado depois.")
	@ApiResponse(responseCode = "201", description = "Hub registado.")
	@ApiResponse(responseCode = "400", description = "Dados inválidos.")
	@ApiResponse(responseCode = "409", description = "Já existe um hub com este identificador.")
	@ResponseStatus(HttpStatus.CREATED)
	HubView create(@Valid @RequestBody NewHub request) {
		return fleet.createHub(request.identifier(), request.name(), request.latitude(),
				request.longitude(), request.capacity());
	}

	@GetMapping
	@Operation(summary = "Listar os hubs (ADMIN e OPERATOR)", description = "Inclui os hubs inativos, com a ocupação e as bicicletas elegíveis de cada um.")
	@ApiResponse(responseCode = "200", description = "Todos os hubs.")
	List<HubView> list() {
		return fleet.listHubs();
	}
}
