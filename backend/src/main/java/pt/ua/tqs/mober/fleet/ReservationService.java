package pt.ua.tqs.mober.fleet;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import pt.ua.tqs.mober.user.User;
import pt.ua.tqs.mober.user.UserRepository;
import jakarta.persistence.EntityManager;

@Service
class ReservationService {
    record HubView(String identifier, String name) { }
    record ReservationView(Long id, String status, String bicycleFleetId, HubView hub,
                           Instant createdAt, Instant expiresAt,
                           BigDecimal reservationFeeAmount, String depositStatus) { }
    private final ReservationRepository reservations;
    private final BicycleRepository bicycles;
    private final UserRepository users;
    private final FleetProperties properties;
    private final Clock clock;
    private final EntityManager entityManager;
    private final PaymentService paymentService;
    private final PaymentRepository paymentRepository;
    private final SimulatedDepositService deposits;
    private final BigDecimal reservationFee;
    private final BigDecimal depositAmount;

    @Autowired
    ReservationService(ReservationRepository reservations, BicycleRepository bicycles, UserRepository users,
                       FleetProperties properties, Clock clock, EntityManager entityManager,
                       PaymentService paymentService, PaymentRepository paymentRepository,
                       SimulatedDepositService deposits,
                       @Value("${mober.pricing.reservation-fee:5.00}") BigDecimal reservationFee,
                       @Value("${mober.pickup.deposit-amount:10.00}") BigDecimal depositAmount) {
        if (reservationFee.signum() < 0 || reservationFee.scale() > 2) {
            throw new IllegalArgumentException("Taxa de reserva inválida.");
        }
        if (depositAmount.signum() <= 0 || depositAmount.scale() > 2) {
            throw new IllegalArgumentException("Caução inválida.");
        }
        this.reservations = reservations;
        this.bicycles = bicycles;
        this.users = users;
        this.properties = properties;
        this.clock = clock;
        this.entityManager = entityManager;
        this.paymentService = paymentService;
        this.paymentRepository = paymentRepository;
        this.deposits = deposits;
        this.reservationFee = reservationFee;
        this.depositAmount = depositAmount;
    }

    @Transactional
    ReservationView create(Long userId, String fleetId) {
        return create(userId, fleetId, null);
    }

    @Transactional
    ReservationView create(Long userId, String fleetId, String idempotencyKey) {
        User user = users.findByIdForUpdate(userId).orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED));
        if (idempotencyKey != null && !idempotencyKey.isBlank()) {
            Optional<Payment> existingPayment = paymentRepository.findByIdempotencyKey(idempotencyKey.strip());
            if (existingPayment.isPresent()) {
                Payment p = existingPayment.get();
                if (!p.getUser().getId().equals(userId)) {
                    throw new ReservationConflict("IDEMPOTENCY_KEY_CONFLICT", "A chave de idempotência pertence a outro utilizador.");
                }
                if (p.getReservation() != null && p.getStatus() == Payment.Status.SUCCEEDED) {
                    return view(p.getReservation());
                }
            }
        }
        if (reservations.findByActiveUserId(userId).isPresent()) {
            throw new ReservationConflict("ACTIVE_RESERVATION_EXISTS", "Já tens uma reserva ativa.");
        }
        Bicycle bike = bicycles.findByFleetIdForUpdate(fleetId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Bicicleta inexistente."));
        if (!bike.isEligibleForBooking(properties.minBatteryPercent())) {
            throw new ReservationConflict("BICYCLE_NOT_ELIGIBLE", "A bicicleta já não está elegível para reserva.");
        }
        // A caução é autorizada antes da taxa: se falhar, a taxa nunca chega a ser cobrada.
        // As restrições únicas da reserva (utilizador e bicicleta ativos) já foram garantidas acima,
        // sob bloqueio pessimista do utilizador e da bicicleta, antes de qualquer cobrança.
        String depositKey = "res-" + UUID.randomUUID();
        DepositAuthorization deposit;
        try {
            deposit = deposits.authorize(depositKey, user, depositAmount);
            if (deposit.getStatus() != DepositAuthorization.Status.AUTHORIZED) {
                throw new ReservationConflict("DEPOSIT_FAILED", "Não foi possível autorizar a caução.");
            }
        } catch (ReservationConflict ex) {
            throw ex;
        } catch (RuntimeException ex) {
            throw new ReservationConflict("DEPOSIT_FAILED", "Não foi possível autorizar a caução.");
        }

        Payment feePayment = paymentService.chargeReservationFee(user, null, reservationFee, idempotencyKey);
        if (feePayment.getStatus() != Payment.Status.SUCCEEDED) {
            throw new ReservationConflict("RESERVATION_FEE_FAILED", "Não foi possível cobrar a taxa de reserva.");
        }

        Reservation reservation = new Reservation(user, bike, clock.instant());
        reservation.setReservationFeeAmount(reservationFee);
        reservation.setDepositOperationKey(deposit.getOperationKey());
        bike.setStatus(BicycleStatus.RESERVADA);
        reservation = reservations.saveAndFlush(reservation);
        feePayment.setReservation(reservation);
        return view(reservation);
    }

    @Transactional(readOnly = true)
    Optional<ReservationView> active(Long userId) {
        Instant now = clock.instant();
        return reservations.findByActiveUserId(userId).filter(r -> now.isBefore(r.getExpiresAt())).map(ReservationService::view);
    }

    @Transactional
    void expire(Long id) {
        Reservation candidate = reservations.findById(id).orElse(null);
        if (candidate == null) return;
        // Every operation that changes bicycle state takes the bicycle lock first.
        Bicycle bicycle = bicycles.findByFleetIdForUpdate(candidate.getBicycle().getFleetId()).orElseThrow();
        // Refresh after the lock: another worker may have expired this reservation while we waited.
        entityManager.refresh(candidate);
        if (!bicycle.hasPendingPickup()) {
            candidate.expire(clock.instant());
            if (candidate.getStatus() == Reservation.Status.EXPIRADA && candidate.getDepositOperationKey() != null) {
                deposits.release(candidate.getDepositOperationKey());
            }
        }
    }

    private static ReservationView view(Reservation r) {
        String depositStatus = r.getDepositOperationKey() != null ? "AUTHORIZED" : "NONE";
        return new ReservationView(r.getId(), r.getStatus().name(), r.getBicycle().getFleetId(),
                new HubView(r.getHub().getIdentifier(), r.getHub().getName()), r.getCreatedAt(), r.getExpiresAt(),
                r.getReservationFeeAmount(), depositStatus);
    }
}
