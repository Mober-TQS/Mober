package pt.ua.tqs.mober.maintenance;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import pt.ua.tqs.mober.fleet.Bicycle;
import pt.ua.tqs.mober.fleet.BicycleMaintenance;
import pt.ua.tqs.mober.user.UserRepository;

/** Reporte de uma avaria pelo estafeta que está a usar a bicicleta (US-EST-08). */
@Service
class FaultReportService {

	record FaultReportView(Long ticketId, String fleetId, TicketStatus status, Instant dueAt) {
	}

	private final TicketRepository tickets;
	private final BicycleMaintenance bicycles;
	private final UserRepository users;
	private final TicketProperties properties;
	private final Clock clock;

	FaultReportService(TicketRepository tickets, BicycleMaintenance bicycles, UserRepository users,
			TicketProperties properties, Clock clock) {
		this.tickets = tickets;
		this.bicycles = bicycles;
		this.users = users;
		this.properties = properties;
		this.clock = clock;
	}

	/**
	 * Termina a viagem, bloqueia a bicicleta e abre o ticket, tudo na mesma transação (BR-EST08-07). A bicicleta é a
	 * da viagem aberta: o pedido não a pode escolher (BR-EST08-06).
	 */
	@Transactional
	FaultReportView report(Long courierId, String description, BigDecimal latitude, BigDecimal longitude) {
		Instant now = clock.instant();
		Bicycle bicycle = bicycles.endRideForFault(courierId, now)
				.orElseThrow(() -> new TicketException.Conflict(
						"Não tens uma viagem em curso, por isso não há bicicleta para reportar"));
		Ticket ticket = tickets.save(Ticket.reported(bicycle, users.getReferenceById(courierId),
				description.strip(), latitude, longitude, now, properties.sla()));
		return new FaultReportView(ticket.getId(), bicycle.getFleetId(), ticket.getStatus(), ticket.getDueAt());
	}
}
