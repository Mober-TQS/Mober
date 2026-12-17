package pt.ua.tqs.mober.maintenance;

import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.fasterxml.jackson.annotation.JsonIgnore;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import pt.ua.tqs.mober.OpenApiConfig;

/** Reporte de avarias pelo estafeta (US-EST-08). */
@Tag(name = "Avarias", description = "Reporte de uma avaria na bicicleta em uso (COURIER)")
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
@RestController
@RequestMapping("/api/fault-reports")
class FaultReportController {

	/** A localização é opcional, mas latitude e longitude vêm sempre juntas (BR-EST08-05). */
	@Schema(description = "Reporte de avaria; a localização é opcional, mas latitude e longitude vêm juntas")
	record NewFaultReport(
			@Schema(description = "Descrição da avaria") @NotBlank @Size(max = Ticket.MAX_DESCRIPTION) String description,
			@Schema(description = "Latitude onde está a bicicleta, de -90 a 90") @DecimalMin("-90") @DecimalMax("90") BigDecimal latitude,
			@Schema(description = "Longitude onde está a bicicleta, de -180 a 180") @DecimalMin("-180") @DecimalMax("180") BigDecimal longitude) {

		@JsonIgnore
		@AssertTrue(message = "A latitude e a longitude têm de vir juntas")
		boolean isLocationComplete() {
			return (latitude == null) == (longitude == null);
		}
	}

	private final FaultReportService reports;

	FaultReportController(FaultReportService reports) {
		this.reports = reports;
	}

	/** Não indica a bicicleta: é a da viagem em curso de quem faz o pedido. */
	@PostMapping
	@ResponseStatus(HttpStatus.CREATED)
	@Operation(summary = "Reportar uma avaria na bicicleta da viagem em curso",
			description = "A bicicleta é a da viagem ativa de quem faz o pedido. A localização é opcional, mas latitude e longitude vêm juntas.")
	@ApiResponse(responseCode = "201", description = "Avaria registada e ticket aberto.")
	@ApiResponse(responseCode = "400", description = "Descrição em falta ou localização incompleta.")
	@ApiResponse(responseCode = "409", description = "Sem viagem ativa.")
	FaultReportService.FaultReportView report(@AuthenticationPrincipal Jwt jwt,
			@Valid @RequestBody NewFaultReport request) {
		return reports.report(Long.valueOf(jwt.getSubject()), request.description(), request.latitude(),
				request.longitude());
	}
}
