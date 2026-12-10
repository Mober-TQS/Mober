package pt.ua.tqs.mober.fleet;

import java.time.Clock;
import java.time.Instant;
import java.util.Optional;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import pt.ua.tqs.mober.user.User;
import pt.ua.tqs.mober.user.UserRepository;

/** Levantamento mínimo de uma bicicleta, sempre a partir de uma reserva (BR-EST08-01 a BR-EST08-03). */
@Service
class RideService {

	record HubView(String identifier, String name) {
	}

	record RideView(Long id, String bicycleFleetId, HubView hub, Instant startedAt) {
	}

	private final UsageRepository usages;
	private final UsagePeriodRepository periods;
	private final ReservationRepository reservations;
	private final BicycleRepository bicycles;
	private final UserRepository users;
	private final PickupAttemptRepository attempts;
	private final UsageProperties properties;
	private final Clock clock;

	RideService(UsageRepository usages, UsagePeriodRepository periods, ReservationRepository reservations,
			BicycleRepository bicycles, UserRepository users, PickupAttemptRepository attempts, UsageProperties properties, Clock clock) {
		this.usages = usages;
		this.periods = periods;
		this.reservations = reservations;
		this.bicycles = bicycles;
		this.users = users;
		this.attempts = attempts;
		this.properties = properties;
		this.clock = clock;
	}

	/**
	 * Levanta a bicicleta da reserva ativa do estafeta. Bloqueia primeiro o estafeta e depois a bicicleta, pela mesma
	 * ordem da reserva, e só então lê a reserva: um duplo clique ou a expiração em simultâneo são tratados um a um.
	 *
	 * <p>{@code noRollbackFor}: quando a reserva já passou do prazo, a expiração fica gravada apesar do erro. Os
	 * outros conflitos são lançados antes de qualquer alteração.
	 */
	@Transactional(noRollbackFor = RideConflict.class)
	RideView pickUp(Long userId) {
		User courier = users.findByIdForUpdate(userId)
				.orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED));
		if (usages.findByActiveUserId(userId).isPresent() || attempts.findByPendingUserId(userId).isPresent()) {
			throw new RideConflict("RIDE_ALREADY_OPEN", "Já tens uma viagem em curso.");
		}
		String fleetId = reservations.findActiveBicycleFleetId(userId)
				.orElseThrow(() -> new RideConflict("NO_ACTIVE_RESERVATION", "Não tens uma reserva ativa."));
		Bicycle bicycle = bicycles.findByFleetIdForUpdate(fleetId).orElseThrow();
		Reservation reservation = reservations.findByActiveUserId(userId).orElseThrow(RideService::expired);
		Instant now = clock.instant();
		if (!now.isBefore(reservation.getExpiresAt())) {
			reservation.expire(now);
			throw expired();
		}
		if (bicycle.getStatus() != BicycleStatus.RESERVADA || bicycle.isFaultBlocked() || bicycle.hasPendingPickup()) {
			throw new RideConflict("BICYCLE_NOT_AVAILABLE", "A bicicleta reservada já não pode ser levantada.");
		}
		Hub hub = bicycle.getCurrentHub();
		reservation.pickUp();
		bicycle.setStatus(BicycleStatus.EM_USO);
		bicycle.setCurrentHub(null);
		Usage usage = usages.save(new Usage(courier, now, properties.maxDuration()));
		return view(periods.save(new UsagePeriod(usage, bicycle, reservation, hub, now)));
	}

	@Transactional(readOnly = true)
	Optional<RideView> active(Long userId) {
		return periods.findOpenByCourier(userId).map(RideService::view);
	}

	private static RideConflict expired() {
		return new RideConflict("RESERVATION_EXPIRED", "A tua reserva expirou. Faz uma nova.");
	}

	/** Para a API, a viagem em curso é a utilização, com a bicicleta do período aberto. */
	private static RideView view(UsagePeriod period) {
		Hub hub = period.getPickupHub();
		return new RideView(period.getUsage().getId(), period.getBicycle().getFleetId(),
				new HubView(hub.getIdentifier(), hub.getName()), period.getStartedAt());
	}
}
