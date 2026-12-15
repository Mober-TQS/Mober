package pt.ua.tqs.mober.fleet;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;
import java.util.List;
import java.util.ArrayList;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import pt.ua.tqs.mober.user.UserRepository;

/** O que a gestão de tickets pode fazer às bicicletas e viagens, sem expor as entidades fora da frota. */
@Component
public class BicycleMaintenance {

	/** O que um reporte de avaria apanhou: a bicicleta e o período de uso que acabou de fechar. */
	public record EndedRide(Bicycle bicycle, UsagePeriod period) {
	}

	/** O que uma avaria comunicada pela bicicleta apanhou; sem período se ela não estava em viagem. */
	public record DetectedFault(Bicycle bicycle, UsagePeriod period) {
	}

	private static final Logger LOG = LoggerFactory.getLogger(BicycleMaintenance.class);

	private final BicycleRepository bicycles;
	private final FaultOccurrenceRepository occurrences;
	private final org.springframework.context.ApplicationEventPublisher events;

	record FaultChanged(String fleetId) {}
	private final UsagePeriodRepository periods;
	private final UserRepository users;
	private final FleetService fleet;
	private final ReservationRepository reservations;
	private final PaymentService payments;
	private final SimulatedDepositService deposits;

	BicycleMaintenance(BicycleRepository bicycles, UsagePeriodRepository periods, UserRepository users,
			FleetService fleet, ReservationRepository reservations, PaymentService payments,
			SimulatedDepositService deposits, FaultOccurrenceRepository occurrences,
			org.springframework.context.ApplicationEventPublisher events) {
		this.events = events;
		this.occurrences = occurrences;
		this.bicycles = bicycles;
		this.periods = periods;
		this.users = users;
		this.fleet = fleet;
		this.reservations = reservations;
		this.payments = payments;
		this.deposits = deposits;
	}

	/** Bloqueia a bicicleta até ao fim da transação de quem chama, que por isso tem de existir. */
	@Transactional(propagation = Propagation.MANDATORY)
	public Optional<Bicycle> lock(String fleetId) {
		return bicycles.findByFleetIdForUpdate(fleetId);
	}

	/**
	 * Termina a viagem aberta do estafeta por causa de uma avaria: fecha o período de uso e a utilização, e a
	 * bicicleta fica {@code SUSPEITA_AVARIA}, onde estiver, sem poder ser reservada (BR-EST08-07). A viagem não é
	 * cobrada. Devolve nada se o estafeta não tiver uma viagem aberta.
	 *
	 * <p>Bloqueia o estafeta e depois a bicicleta, pela mesma ordem da reserva e do levantamento: dois reportes
	 * simultâneos são tratados um a um e o segundo já não encontra a viagem.
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public Optional<EndedRide> endRideForFault(Long courierId, Instant when) {
		users.findByIdForUpdate(courierId);
		return periods.findOpenBicycleFleetId(courierId).map(fleetId -> {
			Bicycle bicycle = bicycles.findByFleetIdForUpdate(fleetId).orElseThrow();
			UsagePeriod period = periods.findOpenByCourier(courierId).orElseThrow();
			endRideForFree(bicycle, period, when);
			return new EndedRide(bicycle, period);
		});
	}

	public record Finding(DetectedFault detected, String code) {}

	/** A fila é persistida sob o bloqueio da bicicleta e drenada no fim do levantamento. */
	@Transactional(propagation = Propagation.MANDATORY)
	public List<Finding> applyFault(String fleetId, VehicleFault incoming, Instant now) {
		Optional<Long> courier = findCourierWith(fleetId);
		courier.ifPresent(users::findByIdForUpdate);
		Bicycle bicycle = bicycles.findByFleetIdForUpdate(fleetId).orElse(null);
		if (bicycle == null) return List.of();
		// BR-TEL-09: a retirada é definitiva. Nem uma leitura saudável deve alterar o histórico.
		if (bicycle.getStatus() == BicycleStatus.RETIRADA) {
			if (incoming != null && incoming.code() != null) {
				LOG.info("Avaria {} na bicicleta {}, que já foi retirada da frota", incoming.code(), fleetId);
			}
			return List.of();
		}
		Long id = bicycle.getId();
		boolean deferred = bicycle.hasPendingPickup() || !findCourierWith(fleetId).equals(courier);
		FaultOccurrence known = incoming == null || incoming.faultId() == null ? null
				: occurrences.findByBicycleIdAndFaultId(id, incoming.faultId()).orElse(null);
		if (deferred) {
			if (incoming != null && known == null && incoming.code() != null) {
				occurrences.save(new FaultOccurrence(id, incoming));
			}
			return List.of();
		}
		List<Finding> findings = new ArrayList<>();
		for (FaultOccurrence entry : occurrences.findByBicycleIdAndPendingTrueOrderByObservedAtAscIdAsc(id)) {
			process(bicycle, entry.reading(fleetId), entry, now, findings);
			entry.processed();
		}
		if (incoming == null) return findings;
		if (known == null) {
			FaultOccurrence entry = new FaultOccurrence(id, incoming);
			process(bicycle, incoming, entry, now, findings);
			if (incoming.faultId() != null) {
				entry.processed();
				occurrences.save(entry);
			}
		} else if (incoming.faultId().equals(bicycle.reportedFaultId())) {
			bicycle.registerFault(incoming.code(), timestamp(incoming, now), incoming.faultId());
		} else if (known.awaitsConfirmationOf(incoming) && bicycle.getStatus() == BicycleStatus.EM_USO) {
			confirmDelayedFault(bicycle, known, incoming, now);
		}
		return findings;
	}

	/** O ticket já existe. Só uma leitura mais recente pode terminar a viagem original. */
	private void confirmDelayedFault(Bicycle bicycle, FaultOccurrence entry, VehicleFault fault, Instant now) {
		periods.findByActiveBicycleIdForUpdate(bicycle.getId()).filter(entry::matches).ifPresent(period -> {
			if (bicycle.registerFault(fault.code(), timestamp(fault, now), fault.faultId())) {
				endRideForFree(bicycle, period, now);
				entry.clearConfirmation();
			}
		});
	}

	private static Instant timestamp(VehicleFault fault, Instant now) {
		return fault.timestamp().isAfter(now) ? now : fault.timestamp();
	}

	private void process(Bicycle bicycle, VehicleFault fault, FaultOccurrence entry, Instant now, List<Finding> findings) {
		boolean changed = bicycle.registerFault(fault.code(), timestamp(fault, now), fault.faultId());
		if (fault.code() == null || (!changed && fault.faultId() == null)) return;
		// Uma ocorrência inédita atrasada merece ticket, sem substituir a leitura mais recente.
		detect(bicycle, fault, now, changed).ifPresent(d -> {
			if (!changed && fault.critical() && d.period() != null) {
				entry.awaitConfirmation(d.period().getId());
			}
			findings.add(new Finding(d, fault.code()));
		});
	}

	private Optional<DetectedFault> detect(Bicycle bicycle, VehicleFault fault, Instant now, boolean current) {
		return switch (bicycle.getStatus()) {
			// Também fora de serviço: sem ticket, a avaria seria dada como reparada no regresso ao serviço
			case DISPONIVEL, SUSPEITA_AVARIA, MANUTENCAO -> {
				blockForFault(bicycle);
				yield Optional.of(new DetectedFault(bicycle, null));
			}
			case RESERVADA -> {
				reservations.findByActiveBicycleId(bicycle.getId()).ifPresent(reservation -> cancelForFree(reservation, now));
				blockForFault(bicycle);
				yield Optional.of(new DetectedFault(bicycle, null));
			}
			case EM_USO -> {
				UsagePeriod period = periods.findByActiveBicycleIdForUpdate(bicycle.getId()).orElse(null);
				if (current && fault.critical() && period != null) {
					endRideForFree(bicycle, period, now);
				}
				blockForFault(bicycle);
				yield Optional.of(new DetectedFault(bicycle, period));
			}
			case RETIRADA -> Optional.empty();
		};
	}

	private Optional<Long> findCourierWith(String fleetId) {
		return periods.findOpenCourierId(fleetId).or(() -> reservations.findActiveCourierId(fleetId));
	}

	private void endRideForFree(Bicycle bicycle, UsagePeriod period, Instant when) {
		Usage usage = period.getUsage();
		period.end(when);
		usage.end(when, BigDecimal.ZERO, BigDecimal.ZERO, null);
		bicycle.setStatus(BicycleStatus.SUSPEITA_AVARIA);
		blockForFault(bicycle);
		if (usage.getDepositOperationKey() != null) {
			deposits.release(usage.getDepositOperationKey());
		}
		if (isPositive(usage.getReservationFeePaid())) {
			payments.refundReservationDifference(usage.getUser(), usage, usage.getReservationFeePaid(),
					"fault-refund:ride-" + usage.getId());
		}
	}

	/** Se o prazo já passou, é só uma expiração que a tarefa automática ainda não tratou: a taxa não se devolve. */
	private void cancelForFree(Reservation reservation, Instant now) {
		boolean overdue = !now.isBefore(reservation.getExpiresAt());
		if (overdue) {
			reservation.expire(now);
		} else {
			reservation.cancel();
		}
		if (reservation.getDepositOperationKey() != null) {
			deposits.release(reservation.getDepositOperationKey());
		}
		if (!overdue && isPositive(reservation.getReservationFeeAmount())) {
			payments.refundReservationFee(reservation.getUser(), reservation, reservation.getReservationFeeAmount(),
					"fault-refund:res-" + reservation.getId());
		}
	}

	private static boolean isPositive(BigDecimal amount) {
		return amount != null && amount.signum() > 0;
	}

	/**
	 * Impede novas reservas e levantamentos. A bicicleta, que já deve estar bloqueada com {@link #lock}, mantém o
	 * estado e o hub, para o operador saber onde a encontrar.
	 */
	public void blockForFault(Bicycle bicycle) {
		if (!bicycle.isFaultBlocked()) {
			bicycle.setFaultBlocked(true);
			events.publishEvent(new FaultChanged(bicycle.getFleetId()));
		}
	}

	/**
	 * Devolve ao serviço uma bicicleta reparada (BR-MAN-14): retira o impedimento por avaria e, se estiver fora de um
	 * hub, coloca-a {@code DISPONIVEL} no hub indicado (BR-MAN-16). Uma bicicleta {@code SUSPEITA_AVARIA} passa por
	 * {@code MANUTENCAO}: a recolha e a reparação acontecem no mesmo fecho. Em viagem, só perde o impedimento, para
	 * poder ser reservada depois da devolução. Noutros estados, a bicicleta não muda.
	 * Quem chama já deve ter a bicicleta bloqueada; o hub é bloqueado aqui (ordem: bicicleta, depois hub).
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public void returnToService(Bicycle bicycle, String hubIdentifier) {
		switch (bicycle.getStatus()) {
			case DISPONIVEL -> bicycle.setFaultBlocked(false);
			case EM_USO -> {
				occurrences.findByBicycleIdAndAwaitingPeriodIdIsNotNull(bicycle.getId())
						.forEach(FaultOccurrence::clearConfirmation);
				bicycle.setFaultBlocked(false);
			}
			case MANUTENCAO, SUSPEITA_AVARIA -> {
				if (hubIdentifier == null || hubIdentifier.isBlank()) {
					throw new FleetException.InvalidRequest("É obrigatório indicar o hub onde a bicicleta fica");
				}
				fleet.placeInHub(bicycle, hubIdentifier);
				bicycle.setFaultBlocked(false);
				if (bicycle.getStatus() == BicycleStatus.SUSPEITA_AVARIA) {
					bicycle.setStatus(BicycleStatus.MANUTENCAO);
				}
				bicycle.setStatus(BicycleStatus.DISPONIVEL);
			}
			default -> {
				return;
			}
		}
		if (bicycle.repairPending()) {
			events.publishEvent(new FaultChanged(bicycle.getFleetId()));
		}
	}
}
