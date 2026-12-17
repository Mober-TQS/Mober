package pt.ua.tqs.mober.availability;

import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.util.List;
import java.util.Comparator;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import pt.ua.tqs.mober.OpenApiConfig;

@RestController
@RequestMapping("/api/hubs")
public class HubAvailabilityController {

	private static final String TAG = "Hubs";
	@Schema(name = "HubAvailability", description = "Disponibilidade de um posto ativo")
	public record HubResponse(
			@Schema(description = "Identificador do hub") String identifier,
			@Schema(description = "Nome do hub") String name,
			@Schema(description = "Latitude em graus decimais") BigDecimal latitude,
			@Schema(description = "Longitude em graus decimais") BigDecimal longitude,
			@Schema(description = "Bicicletas que se podem reservar") int availableCount,
			@Schema(description = "Bicicletas que se podem reservar, com a bateria") List<HubAvailabilityService.AvailableBike> bikes,
			@Schema(description = "Vagas livres para devolução") long freeSlots,
			@Schema(description = "Distância em km às coordenadas pedidas; vazio sem coordenadas") Double distanceKm) { }

	private final ObjectProvider<HubAvailabilityService.Source> sources;

	public HubAvailabilityController(ObjectProvider<HubAvailabilityService.Source> sources) {
		this.sources = sources;
	}

	@GetMapping("/availability")
	@Operation(tags = TAG, summary = "Consultar disponibilidade dos postos ativos",
			description = "Com latitude e longitude, ordena por distância; não aplica raio de pesquisa.",
			security = @SecurityRequirement(name = OpenApiConfig.BEARER_AUTH))
	@ApiResponse(responseCode = "200", description = "Postos ativos com bicicletas elegíveis e vagas livres.")
	@ApiResponse(responseCode = "400", description = "Só uma das coordenadas ou coordenadas fora dos limites.")
	@ApiResponse(responseCode = "503", description = "Origem de dados de postos indisponível.")
	public List<HubResponse> availability(
			@Parameter(description = "Latitude de quem pede, de -90 a 90; vem sempre com a longitude") @RequestParam(required = false) Double latitude,
			@Parameter(description = "Longitude de quem pede, de -180 a 180; vem sempre com a latitude") @RequestParam(required = false) Double longitude) {
		if ((latitude == null) != (longitude == null) || (latitude != null
				&& (!Double.isFinite(latitude) || !Double.isFinite(longitude)
				|| Math.abs(latitude) > 90 || Math.abs(longitude) > 180))) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Latitude e longitude inválidas");
		}
		HubAvailabilityService.Source source = sources.getIfAvailable();
		if (source == null) {
			throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Origem de dados de postos indisponível");
		}
		var result = new HubAvailabilityService(source).findAvailability().stream()
				.map(hub -> new HubResponse(hub.identifier(), hub.name(), hub.latitude(), hub.longitude(),
						hub.availableCount(), hub.bikes(), hub.freeSlots(), latitude == null ? null
								: distanceKm(latitude, longitude, hub.latitude().doubleValue(), hub.longitude().doubleValue())))
				.toList();
		return latitude == null ? result : result.stream()
				.sorted(Comparator.comparing(HubResponse::distanceKm).thenComparing(HubResponse::identifier)).toList();
	}

	@GetMapping("/availability/replacements")
	@Operation(tags = TAG, summary = "Consultar postos com bicicletas elegíveis para troca",
			description = "Exclui postos sem bicicletas elegíveis. Com coordenadas, ordena por distância; não aplica raio de pesquisa.",
			security = @SecurityRequirement(name = OpenApiConfig.BEARER_AUTH))
	@ApiResponse(responseCode = "200", description = "Postos com pelo menos uma bicicleta elegível.")
	@ApiResponse(responseCode = "400", description = "Só uma das coordenadas ou coordenadas fora dos limites.")
	@ApiResponse(responseCode = "503", description = "Origem de dados de postos indisponível.")
	public List<HubResponse> replacements(
			@Parameter(description = "Latitude de quem pede, de -90 a 90; vem sempre com a longitude") @RequestParam(required = false) Double latitude,
			@Parameter(description = "Longitude de quem pede, de -180 a 180; vem sempre com a latitude") @RequestParam(required = false) Double longitude) {
		return availability(latitude, longitude).stream().filter(hub -> hub.availableCount() > 0).toList();
	}

	private static double distanceKm(double lat1, double lon1, double lat2, double lon2) {
		double dLat = Math.toRadians(lat2 - lat1);
		double dLon = Math.toRadians(lon2 - lon1);
		double a = Math.pow(Math.sin(dLat / 2), 2) + Math.cos(Math.toRadians(lat1))
				* Math.cos(Math.toRadians(lat2)) * Math.pow(Math.sin(dLon / 2), 2);
		return 6371.0088 * 2 * Math.atan2(Math.sqrt(a), Math.sqrt(Math.max(0, 1 - a)));
	}
}
