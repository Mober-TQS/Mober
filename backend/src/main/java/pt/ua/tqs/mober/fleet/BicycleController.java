package pt.ua.tqs.mober.fleet;

import java.math.BigDecimal;
import java.net.URI;
import java.util.List;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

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

	record NewBicycle(
			@NotBlank @Pattern(regexp = HubController.IDENTIFIER_PATTERN) String fleetId,
			@NotBlank @Size(max = 64) String hubIdentifier) {
	}

	/** O hub só é necessário (e só é considerado) ao ativar, ou seja, ao passar para DISPONIVEL. */
	record StatusChange(@NotNull BicycleStatus status, @Size(max = 64) String hubIdentifier) {
	}

	/** O hub de origem permite recusar um movimento feito com uma vista desatualizada (BR-INV-11). */
	record Move(
			@NotBlank @Pattern(regexp = HubController.IDENTIFIER_PATTERN) String fromHubIdentifier,
			@NotBlank @Pattern(regexp = HubController.IDENTIFIER_PATTERN) String toHubIdentifier) {
	}

	/**
	 * Inteiro de 0 a 100 (BR-INV-12). É um {@code BigDecimal} sem casas decimais porque o Jackson converte
	 * {@code 80.5} num {@code Integer} sem erro, ficando gravado 80.
	 */
	record BatteryReading(
			@NotNull @DecimalMin("0") @DecimalMax("100") @Digits(integer = 3, fraction = 0) BigDecimal batteryPercent) {
	}

	private final FleetService fleet;

	BicycleController(FleetService fleet) {
		this.fleet = fleet;
	}

	@PostMapping
	ResponseEntity<BicycleView> register(@Valid @RequestBody NewBicycle request) {
		BicycleView bicycle = fleet.registerBicycle(request.fleetId(), request.hubIdentifier());
		return ResponseEntity.created(URI.create("/api/bicycles/" + bicycle.fleetId())).body(bicycle);
	}

	@GetMapping
	List<BicycleView> list(@RequestParam(required = false) BicycleStatus status,
			@RequestParam(required = false) String hub) {
		return fleet.listBicycles(status, hub);
	}

	@GetMapping("/{fleetId}")
	BicycleView get(@PathVariable String fleetId) {
		return fleet.getBicycle(fleetId);
	}

	/** Desativar (MANUTENCAO), ativar (DISPONIVEL num hub) ou retirar (RETIRADA). */
	@PatchMapping("/{fleetId}/status")
	BicycleView changeStatus(@PathVariable String fleetId, @Valid @RequestBody StatusChange request) {
		return fleet.changeStatus(fleetId, request.status(), request.hubIdentifier());
	}

	/** Mover uma bicicleta disponível de um hub para outro durante o rebalanceamento. */
	@PatchMapping("/{fleetId}/hub")
	BicycleView move(@PathVariable String fleetId, @Valid @RequestBody Move request) {
		return fleet.moveBicycle(fleetId, request.fromHubIdentifier(), request.toHubIdentifier());
	}

	/** Registar a bateria depois de uma troca no local. */
	@PatchMapping("/{fleetId}/battery")
	BicycleView recordBattery(@PathVariable String fleetId, @Valid @RequestBody BatteryReading request) {
		return fleet.recordBattery(fleetId, request.batteryPercent().intValueExact());
	}
}
