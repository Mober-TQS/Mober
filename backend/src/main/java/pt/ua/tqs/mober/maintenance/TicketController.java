package pt.ua.tqs.mober.maintenance;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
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
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import pt.ua.tqs.mober.OpenApiConfig;
import pt.ua.tqs.mober.maintenance.TicketService.TicketView;

/** Supervisão (US-ADM-02), consulta e assunção (US-OP-01) e fecho (US-OP-02) de tickets de manutenção. */
@Tag(name = "Tickets", description = "Supervisão e atribuição (ADMIN); consulta, assunção e fecho (OPERATOR)")
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
@RestController
@RequestMapping("/api/tickets")
class TicketController {

	@Schema(description = "Ticket de manutenção novo")
	record NewTicket(
			@Schema(description = "Bicicleta do ticket") @NotBlank @Size(max = 64) String fleetId,
			@Schema(description = "Tipo de ticket") @NotNull TicketType type,
			@Schema(description = "Descrição do problema") @NotBlank @Size(max = Ticket.MAX_DESCRIPTION) String description) {
	}

	@Schema(description = "Operador a quem o ticket é atribuído")
	record Assignment(
			@Schema(description = "Identificador de uma conta OPERATOR") @NotNull Long operatorId) {
	}

	/** O hub só é preciso quando a bicicleta está fora de um hub (BR-MAN-16). */
	@Schema(description = "Fecho do ticket")
	record Closure(
			@Schema(description = "Notas da resolução") @NotBlank @Size(max = Ticket.MAX_RESOLUTION_NOTES) String notes,
			@Schema(description = "Hub onde a bicicleta fica; obrigatório se estiver fora de um hub") @Size(max = 64) String hubIdentifier,
			@Schema(description = "Versão da descrição que o operador viu; o fecho é recusado se mudou entretanto") Integer descriptionVersion) {
	}

	private final TicketService tickets;

	TicketController(TicketService tickets) {
		this.tickets = tickets;
	}

	@GetMapping
	@Operation(summary = "Listar tickets, com filtro opcional por estado e SLA (ADMIN e OPERATOR)",
			description = "Os tickets por concluir aparecem primeiro, do prazo mais próximo para o mais distante. Os filtros combinam-se.")
	@ApiResponse(responseCode = "200", description = "Tickets que cumprem os filtros.")
	@ApiResponse(responseCode = "400", description = "Estado ou SLA desconhecido.")
	List<TicketView> list(@Parameter(description = "Só os tickets neste estado") @RequestParam(required = false) TicketStatus status,
			@Parameter(description = "Só os tickets nesta situação face ao prazo") @RequestParam(required = false) SlaState sla) {
		return tickets.list(status, sla);
	}

	@PostMapping
	@ResponseStatus(HttpStatus.CREATED)
	@Operation(summary = "Abrir um ticket de manutenção para uma bicicleta (ADMIN)",
			description = "O prazo do SLA depende do tipo. Os tickets de avaria e acidente impedem a bicicleta de ser reservada até serem concluídos.")
	@ApiResponse(responseCode = "201", description = "Ticket aberto.")
	@ApiResponse(responseCode = "400", description = "Dados inválidos ou ticket de recolha sem período de uso.")
	@ApiResponse(responseCode = "404", description = "Bicicleta inexistente.")
	@ApiResponse(responseCode = "409", description = "A bicicleta já tem um ticket deste tipo por concluir ou não o pode receber.")
	TicketView create(@Valid @RequestBody NewTicket request) {
		return tickets.create(request.fleetId(), request.type(), request.description());
	}

	@PatchMapping("/{id}/assignee")
	@Operation(summary = "Atribuir um ticket a um operador (ADMIN)", description = "O operador passa a ser o responsável e o único que o pode fechar.")
	@ApiResponse(responseCode = "200", description = "Ticket atribuído.")
	@ApiResponse(responseCode = "400", description = "Operador em falta.")
	@ApiResponse(responseCode = "404", description = "Ticket ou operador inexistente.")
	@ApiResponse(responseCode = "409", description = "Ticket concluído, já assumido por outro operador ou operador sem conta ativa.")
	TicketView assign(@Parameter(description = "Identificador do ticket") @PathVariable Long id, @Valid @RequestBody Assignment request) {
		return tickets.assign(id, request.operatorId());
	}

	@PatchMapping("/{id}/claim")
	@Operation(summary = "Assumir um ticket em aberto (OPERATOR)", description = "O operador da sessão passa a ser o responsável pelo ticket.")
	@ApiResponse(responseCode = "200", description = "Ticket assumido pelo operador da sessão.")
	@ApiResponse(responseCode = "404", description = "Ticket inexistente.")
	@ApiResponse(responseCode = "409", description = "Ticket concluído, já assumido por outro operador ou conta inativa.")
	TicketView claim(@Parameter(description = "Identificador do ticket") @PathVariable Long id, @AuthenticationPrincipal Jwt jwt) {
		return tickets.claim(id, Long.valueOf(jwt.getSubject()));
	}

	/** O operador é o da sessão: só o responsável fecha o ticket (BR-MAN-12). */
	@PatchMapping("/{id}/close")
	@Operation(summary = "Fechar um ticket assumido (OPERATOR)",
			description = "Só o responsável fecha o ticket. O hub é obrigatório quando a bicicleta está fora de um hub.")
	@ApiResponse(responseCode = "200", description = "Ticket fechado.")
	@ApiResponse(responseCode = "400", description = "Dados inválidos.")
	@ApiResponse(responseCode = "404", description = "Ticket, operador ou hub inexistente.")
	@ApiResponse(responseCode = "409", description = "Ticket não assumido ou concluído, operador não responsável ou descrição alterada entretanto.")
	TicketView close(@Parameter(description = "Identificador do ticket") @PathVariable Long id, @AuthenticationPrincipal Jwt jwt, @Valid @RequestBody Closure request) {
		return tickets.close(id, Long.valueOf(jwt.getSubject()), request.notes(), request.hubIdentifier(),
				request.descriptionVersion() == null ? 0 : request.descriptionVersion());
	}
}
