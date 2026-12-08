package pt.ua.tqs.mober.maintenance;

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

import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import pt.ua.tqs.mober.OpenApiConfig;
import pt.ua.tqs.mober.maintenance.TicketService.TicketView;

/** Supervisão de tickets de manutenção (US-ADM-02). */
@Tag(name = "Tickets", description = "Supervisão, criação manual e atribuição de tickets de manutenção (ADMIN)")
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
}
