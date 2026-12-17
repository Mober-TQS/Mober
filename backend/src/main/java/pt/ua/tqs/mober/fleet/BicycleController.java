package pt.ua.tqs.mober.fleet;

import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import pt.ua.tqs.mober.OpenApiConfig;
import pt.ua.tqs.mober.fleet.FleetService.BicycleView;

/** Registo, consulta e mudança administrativa de estado das bicicletas (US-ADM-01) e rebalanceamento (US-OP-03). */
@Tag(name = "Bicicletas", description = "Registo e mudança de estado (ADMIN); movimentação entre hubs e bateria (ADMIN e OPERATOR); consulta (ADMIN e OPERATOR)")
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
@RestController
@RequestMapping("/api/bicycles")
class BicycleController {

	@Schema(description = "Bicicleta nova")
	record NewBicycle(
			@Schema(description = "Identificador: letras sem acentos, números, hífen e _, até 64 caracteres") @NotBlank @Pattern(regexp = HubController.IDENTIFIER_PATTERN) String fleetId,
			@Schema(description = "Hub onde fica, com uma vaga livre") @NotBlank @Size(max = 64) String hubIdentifier) {
	}

	/** O hub só é necessário (e só é considerado) ao ativar, ou seja, ao passar para DISPONIVEL. */
	@Schema(description = "Mudança de estado")
	record StatusChange(
			@Schema(description = "MANUTENCAO (desativar), DISPONIVEL (ativar) ou RETIRADA (retirar)") @NotNull BicycleStatus status,
			@Schema(description = "Hub de destino; obrigatório e só considerado ao ativar") @Size(max = 64) String hubIdentifier) {
	}

	/** O hub de origem permite recusar um movimento feito com uma vista desatualizada (BR-INV-11). */
	@Schema(description = "Movimento entre hubs")
	record Move(
			@Schema(description = "Hub onde a bicicleta está, para recusar um movimento com dados desatualizados") @NotBlank @Pattern(regexp = HubController.IDENTIFIER_PATTERN) String fromHubIdentifier,
			@Schema(description = "Hub de destino, com uma vaga livre") @NotBlank @Pattern(regexp = HubController.IDENTIFIER_PATTERN) String toHubIdentifier) {
	}

	/**
	 * Inteiro de 0 a 100 (BR-INV-12). É um {@code BigDecimal} sem casas decimais porque o Jackson converte
	 * {@code 80.5} num {@code Integer} sem erro, ficando gravado 80.
	 */
	@Schema(description = "Leitura de bateria")
	record BatteryReading(
			@Schema(description = "Bateria, inteiro de 0 a 100") @NotNull @DecimalMin("0") @DecimalMax("100") @Digits(integer = 3, fraction = 0) BigDecimal batteryPercent) {
	}

	private final FleetService fleet;

	BicycleController(FleetService fleet) {
		this.fleet = fleet;
	}

	@PostMapping
	@Operation(summary = "Registar uma bicicleta num hub (ADMIN)", description = "Fica DISPONIVEL, com a bateria desconhecida até à primeira leitura.")
	@ApiResponse(responseCode = "201", description = "Bicicleta registada.")
	@ApiResponse(responseCode = "400", description = "Dados inválidos.")
	@ApiResponse(responseCode = "404", description = "Hub inexistente.")
	@ApiResponse(responseCode = "409", description = "Identificador repetido ou hub sem capacidade.")
	@ResponseStatus(HttpStatus.CREATED)
	BicycleView register(@Valid @RequestBody NewBicycle request) {
		return fleet.registerBicycle(request.fleetId(), request.hubIdentifier());
	}

	@GetMapping
	@Operation(summary = "Listar bicicletas, com filtro opcional por estado e hub (ADMIN e OPERATOR)",
			description = "Sem filtros devolve a frota toda. Os filtros combinam-se.")
	@ApiResponse(responseCode = "200", description = "Bicicletas que cumprem os filtros.")
	@ApiResponse(responseCode = "400", description = "Estado desconhecido.")
	List<BicycleView> list(@Parameter(description = "Só as bicicletas neste estado") @RequestParam(required = false) BicycleStatus status,
			@Parameter(description = "Só as bicicletas neste hub (identificador)") @RequestParam(required = false) String hub) {
		return fleet.listBicycles(status, hub);
	}

	/** Desativar (MANUTENCAO), ativar (DISPONIVEL num hub) ou retirar (RETIRADA). */
	@PatchMapping("/{fleetId}/status")
	@Operation(summary = "Desativar, ativar ou retirar uma bicicleta (ADMIN)",
			description = "Para ativar (DISPONIVEL) é obrigatório indicar o hub.")
	@ApiResponse(responseCode = "200", description = "Estado alterado.")
	@ApiResponse(responseCode = "400", description = "Dados inválidos.")
	@ApiResponse(responseCode = "404", description = "Bicicleta ou hub inexistente.")
	@ApiResponse(responseCode = "409", description = "Transição de estado não permitida ou hub sem capacidade.")
	BicycleView changeStatus(@Parameter(description = "Identificador da bicicleta") @PathVariable String fleetId, @Valid @RequestBody StatusChange request) {
		return fleet.changeStatus(fleetId, request.status(), request.hubIdentifier());
	}

	/** Mover uma bicicleta disponível de um hub para outro durante o rebalanceamento. */
	@PatchMapping("/{fleetId}/hub")
	@Operation(summary = "Mover uma bicicleta disponível para outro hub (ADMIN e OPERATOR)",
			description = "Rebalanceamento: a vaga de origem fica livre e a de destino ocupada na mesma operação.")
	@ApiResponse(responseCode = "200", description = "Bicicleta movida.")
	@ApiResponse(responseCode = "400", description = "Dados inválidos.")
	@ApiResponse(responseCode = "404", description = "Bicicleta ou hub inexistente.")
	@ApiResponse(responseCode = "409", description = "Hub de origem desatualizado, bicicleta indisponível ou hub sem capacidade.")
	BicycleView move(@Parameter(description = "Identificador da bicicleta") @PathVariable String fleetId, @Valid @RequestBody Move request) {
		return fleet.moveBicycle(fleetId, request.fromHubIdentifier(), request.toHubIdentifier());
	}

	/** Registar a bateria depois de uma troca no local. */
	@PatchMapping("/{fleetId}/battery")
	@Operation(summary = "Registar a bateria depois de uma troca no local (ADMIN e OPERATOR)",
			description = "A bicicleta volta a ser elegível para reserva a partir de 75 %.")
	@ApiResponse(responseCode = "200", description = "Bateria registada.")
	@ApiResponse(responseCode = "400", description = "Valor fora de 0 a 100 ou com casas decimais.")
	@ApiResponse(responseCode = "404", description = "Bicicleta inexistente.")
	BicycleView recordBattery(@Parameter(description = "Identificador da bicicleta") @PathVariable String fleetId, @Valid @RequestBody BatteryReading request) {
		return fleet.recordBattery(fleetId, request.batteryPercent().intValueExact());
	}
}
