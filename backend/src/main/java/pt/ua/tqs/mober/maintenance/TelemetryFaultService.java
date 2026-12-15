package pt.ua.tqs.mober.maintenance;

import java.time.Clock;
import java.time.Instant;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import pt.ua.tqs.mober.fleet.BicycleMaintenance;
import pt.ua.tqs.mober.fleet.VehicleFault;

/** Avarias comunicadas pela própria bicicleta, por evento ou na telemetria (SCRUM-300). */
@Service
public class TelemetryFaultService {

	private final TicketRepository tickets;
	private final BicycleMaintenance bicycles;
	private final TicketProperties properties;
	private final Clock clock;

	TelemetryFaultService(TicketRepository tickets, BicycleMaintenance bicycles, TicketProperties properties,
			Clock clock) {
		this.tickets = tickets;
		this.bicycles = bicycles;
		this.properties = properties;
		this.clock = clock;
	}

	/**
	 * Impede a bicicleta de ser usada, acerta a viagem ou a reserva e abre um ticket, se ainda não houver um por
	 * concluir. Pode receber a mesma avaria várias vezes. O fim da avaria não fecha o ticket: quem confirma a
	 * reparação é o operador.
	 */
	@Transactional
	public void handle(VehicleFault fault) {
		// Quase todas as leituras repetem o que já se sabe: não vale a pena bloquear a bicicleta
		if (bicycles.reportedFault(fault.fleetId()).orElse("").equals(fault.code() == null ? "" : fault.code())) {
			return;
		}
		Instant now = clock.instant();
		bicycles.applyFault(fault, now).ifPresent(detected -> {
			if (!tickets.existsByBicycleAndTypeAndStatusNot(detected.bicycle(), TicketType.AVARIA,
					TicketStatus.CONCLUIDO)) {
				tickets.save(Ticket.detected(detected.bicycle(), detected.period(), describe(fault.code()), now,
						properties.sla()));
			}
		});
	}

	private static String describe(String code) {
		String problem = switch (code) {
			case "BRAKE_WEAR" -> "Travões gastos";
			case "FLAT_TIRE" -> "Pneu furado";
			case "BATTERY_OVERHEAT" -> "Bateria sobreaquecida";
			default -> "Avaria";
		};
		return "%s. Detetado pela telemetria (%s).".formatted(problem, code);
	}
}
