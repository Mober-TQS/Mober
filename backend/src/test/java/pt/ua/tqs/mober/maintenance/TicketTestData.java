package pt.ua.tqs.mober.maintenance;

import java.time.Duration;
import java.time.Instant;

import pt.ua.tqs.mober.fleet.Bicycle;

/** Tickets que a API não consegue criar: com outra idade ou já concluídos. Usado por testes de outros pacotes. */
public final class TicketTestData {

	private TicketTestData() {
	}

	/** Um ticket por concluir a que faltam estes minutos para o prazo (negativo: já passou). */
	public static Ticket dueIn(TicketRepository tickets, Bicycle bicycle, long minutes) {
		return tickets.save(ticket(bicycle, minutes));
	}

	public static Ticket closedOnTime(TicketRepository tickets, Bicycle bicycle) {
		Ticket ticket = ticket(bicycle, 60);
		ticket.close(Instant.now());
		return tickets.save(ticket);
	}

	private static Ticket ticket(Bicycle bicycle, long minutes) {
		Duration sla = Duration.ofHours(24);
		Instant createdAt = Instant.now().plus(Duration.ofMinutes(minutes)).minus(sla);
		return new Ticket(bicycle, TicketType.AVARIA, TicketOrigin.MANUAL, "Ticket de teste", createdAt, sla);
	}
}
