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
	 * Impede a bicicleta de ser usada, acerta a viagem ou a reserva e abre um ticket. Se já houver um por concluir,
	 * junta-lhe a avaria, para o operador saber tudo o que tem de reparar. Pode receber a mesma avaria várias vezes. O fim da avaria não fecha o ticket: quem confirma a
	 * reparação é o operador.
	 */
	@Transactional
	public void handle(VehicleFault fault) {
		apply(fault.fleetId(), fault);
	}

	@org.springframework.context.event.EventListener
	@Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
	public void released(pt.ua.tqs.mober.fleet.PickupReleased event) {
		apply(event.fleetId(), null);
	}

	private void apply(String fleetId, VehicleFault fault) {
		Instant now = clock.instant();
		for (var finding : bicycles.applyFault(fleetId, fault, now)) {
			var detected = finding.detected();
			String problem = describe(finding.code());
			var open = tickets.findUnfinishedIds(detected.bicycle(), TicketType.AVARIA).stream()
					.flatMap(id -> tickets.findByIdForUpdate(id).stream()).toList();
			var previous = open.stream().filter(ticket -> ticket.getDescription().contains(problem)).findFirst();
			if (previous.isPresent()) {
				previous.get().confirmAgain();
			} else if (open.stream().noneMatch(ticket -> ticket.addToDescription(problem))) {
				tickets.save(Ticket.detected(detected.bicycle(), detected.period(), problem, now, properties.sla()));
			}
		}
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
