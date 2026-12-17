package pt.ua.tqs.mober.maintenance;

import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import pt.ua.tqs.mober.fleet.BicycleMaintenance;
import pt.ua.tqs.mober.user.UserRepository;

/** Reporte de uma avaria pelo estafeta que está a usar a bicicleta (US-EST-08). */
@Service
class FaultReportService {

	@Schema(description = "Ticket aberto pelo reporte de avaria")
	record FaultReportView(
			@Schema(description = "Identificador do ticket criado") Long ticketId,
			@Schema(description = "Bicicleta reportada") String fleetId,
			@Schema(description = "Estado do ticket") TicketStatus status,
			@Schema(description = "Prazo do SLA") Instant dueAt) {
	}

	private final TicketRepository tickets;
	private final FaultReportRepository reports;
	private final BicycleMaintenance bicycles;
	private final UserRepository users;
	private final TicketProperties properties;
	private final Clock clock;

	FaultReportService(TicketRepository tickets, FaultReportRepository reports, BicycleMaintenance bicycles,
			UserRepository users, TicketProperties properties, Clock clock) {
		this.tickets = tickets;
		this.reports = reports;
		this.bicycles = bicycles;
		this.users = users;
		this.properties = properties;
		this.clock = clock;
	}

	/**
	 * Termina a viagem, bloqueia a bicicleta, grava o reporte e abre o ticket, tudo na mesma transação
	 * (BR-EST08-07). A bicicleta é a da viagem aberta: o pedido não a pode escolher (BR-EST08-06).
	 */
	@Transactional
	FaultReportView report(Long courierId, String description, BigDecimal latitude, BigDecimal longitude) {
		Instant now = clock.instant();
		BicycleMaintenance.EndedRide ride = bicycles.endRideForFault(courierId, now)
				.orElseThrow(() -> new TicketException.Conflict(
						"Não tens uma viagem em curso, por isso não há bicicleta para reportar"));
		FaultReport report = reports.save(new FaultReport(FaultReport.Type.AVARIA, ride.bicycle(),
				users.getReferenceById(courierId), description.strip(), latitude, longitude, now));
		Ticket ticket = tickets.save(Ticket.reported(report, ride.period(), properties.sla()));
		return new FaultReportView(ticket.getId(), ride.bicycle().getFleetId(), ticket.getStatus(), ticket.getDueAt());
	}
}
