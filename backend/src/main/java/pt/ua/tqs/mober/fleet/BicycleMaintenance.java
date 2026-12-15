package pt.ua.tqs.mober.fleet;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;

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
	private final UsagePeriodRepository periods;
	private final UserRepository users;
	private final FleetService fleet;
	private final ReservationRepository reservations;
	private final PaymentService payments;
	private final SimulatedDepositService deposits;

	BicycleMaintenance(BicycleRepository bicycles, UsagePeriodRepository periods, UserRepository users,
			FleetService fleet, ReservationRepository reservations, PaymentService payments,
			SimulatedDepositService deposits) {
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

	/** A última avaria comunicada pela bicicleta que já foi tratada. */
	public Optional<String> reportedFault(String fleetId) {
		return bicycles.findReportedFault(fleetId);
	}

	/**
	 * Aplica o que a bicicleta diz sobre as suas avarias. Uma avaria nova impede reservas; se for crítica, também
	 * termina a viagem em curso; e cancela a reserva, se houver uma. O estafeta não paga nada por isso. Devolve a
	 * bicicleta se a avaria precisar de um ticket.
	 *
	 * <p>Bloqueia o estafeta e depois a bicicleta, pela mesma ordem da reserva e do levantamento. Se entretanto a
	 * bicicleta mudou de mãos, ou se está a ser levantada, não faz nada: a leitura seguinte volta a dar a avaria.
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public Optional<DetectedFault> applyFault(VehicleFault fault, Instant now) {
		Optional<Long> courierId = findCourierWith(fault.fleetId());
		courierId.ifPresent(users::findByIdForUpdate);
		Bicycle bicycle = bicycles.findByFleetIdForUpdate(fault.fleetId()).orElse(null);
		// Um relógio adiantado não pode fazer com que as notícias seguintes pareçam antigas
		Instant at = fault.timestamp().isAfter(now) ? now : fault.timestamp();
		if (bicycle == null || bicycle.hasPendingPickup() || !findCourierWith(fault.fleetId()).equals(courierId)
				|| !bicycle.registerFault(fault.code(), at) || fault.code() == null) {
			return Optional.empty();
		}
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
				if (fault.critical() && period != null) {
					endRideForFree(bicycle, period, now);
				}
				blockForFault(bicycle);
				yield Optional.of(new DetectedFault(bicycle, period));
			}
			case RETIRADA -> {
				LOG.info("Avaria {} na bicicleta {}, que já foi retirada da frota", fault.code(), fault.fleetId());
				yield Optional.empty();
			}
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
		bicycle.setFaultBlocked(true);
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
			case DISPONIVEL, EM_USO -> bicycle.setFaultBlocked(false);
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
				// RESERVADA ou RETIRADA: o fecho não mexe na bicicleta
			}
		}
	}
}
