package pt.ua.tqs.mober.maintenance;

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

	record NewTicket(
			@NotBlank @Size(max = 64) String fleetId,
			@NotNull TicketType type,
			@NotBlank @Size(max = Ticket.MAX_DESCRIPTION) String description) {
	}

	record Assignment(@NotNull Long operatorId) {
	}

	/** O hub só é preciso quando a bicicleta está fora de um hub (BR-MAN-16). */
	record Closure(
			@NotBlank @Size(max = Ticket.MAX_RESOLUTION_NOTES) String notes,
			@Size(max = 64) String hubIdentifier, Integer descriptionVersion) {
	}

	private final TicketService tickets;

	TicketController(TicketService tickets) {
		this.tickets = tickets;
	}

	@GetMapping
	List<TicketView> list(@RequestParam(required = false) TicketStatus status,
			@RequestParam(required = false) SlaState sla) {
		return tickets.list(status, sla);
	}

	@PostMapping
	@ResponseStatus(HttpStatus.CREATED)
	TicketView create(@Valid @RequestBody NewTicket request) {
		return tickets.create(request.fleetId(), request.type(), request.description());
	}

	@PatchMapping("/{id}/assignee")
	TicketView assign(@PathVariable Long id, @Valid @RequestBody Assignment request) {
		return tickets.assign(id, request.operatorId());
	}

	@PatchMapping("/{id}/claim")
	TicketView claim(@PathVariable Long id, @AuthenticationPrincipal Jwt jwt) {
		return tickets.claim(id, Long.valueOf(jwt.getSubject()));
	}

	/** O operador é o da sessão: só o responsável fecha o ticket (BR-MAN-12). */
	@PatchMapping("/{id}/close")
	TicketView close(@PathVariable Long id, @AuthenticationPrincipal Jwt jwt, @Valid @RequestBody Closure request) {
		return tickets.close(id, Long.valueOf(jwt.getSubject()), request.notes(), request.hubIdentifier(),
				request.descriptionVersion() == null ? 0 : request.descriptionVersion());
	}
}
