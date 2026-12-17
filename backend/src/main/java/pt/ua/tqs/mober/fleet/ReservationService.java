package pt.ua.tqs.mober.fleet;

import io.swagger.v3.oas.annotations.media.Schema;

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

import pt.ua.tqs.mober.pricing.Pricing;
import pt.ua.tqs.mober.pricing.PricingService;
import pt.ua.tqs.mober.user.User;
import pt.ua.tqs.mober.user.UserRepository;
import jakarta.persistence.EntityManager;

@Service
class ReservationService {
    @Schema(name = "ReservationHub", description = "Hub onde a bicicleta reservada está")
    record HubView(
            @Schema(description = "Identificador do hub") String identifier,
            @Schema(description = "Nome do hub") String name) { }
    @Schema(description = "Reserva de uma bicicleta")
    record ReservationView(
            @Schema(description = "Identificador da reserva") Long id,
            @Schema(description = "Estado: ATIVA, EXPIRADA, LEVANTADA ou CANCELADA") String status,
            @Schema(description = "Bicicleta reservada") String bicycleFleetId,
            @Schema(description = "Hub da bicicleta reservada") HubView hub,
            @Schema(description = "Quando a reserva foi feita") Instant createdAt,
            @Schema(description = "Quando a reserva expira (30 minutos depois)") Instant expiresAt,
            @Schema(description = "Taxa de reserva cobrada, em euros") BigDecimal reservationFeeAmount,
            @Schema(description = "Estado da caução: AUTHORIZED ou NONE") String depositStatus,
            @Schema(description = "Preço por quilómetro garantido pela reserva, em euros") BigDecimal pricePerKm,
            @Schema(description = "Caução garantida pela reserva, em euros") BigDecimal depositAmount) { }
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
    private final PricingService pricing;
    private final DepositAuthorizationRepository authorizations;

    @Autowired
    ReservationService(ReservationRepository reservations, BicycleRepository bicycles, UserRepository users,
                       FleetProperties properties, Clock clock, EntityManager entityManager,
                       PaymentService paymentService, PaymentRepository paymentRepository,
                       SimulatedDepositService deposits,
                       PricingService pricing, DepositAuthorizationRepository authorizations,
                       @Value("${mober.pricing.reservation-fee:5.00}") BigDecimal reservationFee) {
        if (reservationFee.signum() < 0 || reservationFee.scale() > 2) {
            throw new IllegalArgumentException("Taxa de reserva inválida.");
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
        this.pricing = pricing;
        this.authorizations = authorizations;
    }

    @Transactional
    ReservationView create(Long userId, String fleetId) {
        return create(userId, fleetId, null);
    }

    @Transactional
    ReservationView create(Long userId, String fleetId, String idempotencyKey) {
        return create(userId, fleetId, idempotencyKey, null, null);
    }

    /** Os valores esperados são os que o estafeta viu; um {@code null} não é confirmado. */
    @Transactional
    ReservationView create(Long userId, String fleetId, String idempotencyKey,
                           BigDecimal expectedDepositAmount, BigDecimal expectedPricePerKm) {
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
        // Uma só leitura das tarifas, antes de qualquer cobrança: o que é comparado é o que fica guardado.
        // Fica fora do try da caução, para a recusa não ser convertida em DEPOSIT_FAILED.
        Pricing agreed = pricing.confirm(expectedDepositAmount, expectedPricePerKm);

        // A caução é autorizada antes da taxa: se falhar, a taxa nunca chega a ser cobrada.
        // As restrições únicas da reserva (utilizador e bicicleta ativos) já foram garantidas acima,
        // sob bloqueio pessimista do utilizador e da bicicleta, antes de qualquer cobrança.
        String depositKey = "res-" + UUID.randomUUID();
        DepositAuthorization deposit;
        try {
            deposit = deposits.authorize(depositKey, user, agreed.depositAmount());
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

        Reservation reservation = new Reservation(user, bike, clock.instant(), agreed.pricePerKm());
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
        return reservations.findByActiveUserId(userId).filter(r -> now.isBefore(r.getExpiresAt())).map(this::view);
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

    private ReservationView view(Reservation r) {
        String depositStatus = r.getDepositOperationKey() != null ? "AUTHORIZED" : "NONE";
        // Leitura sem bloqueio: active() corre numa transação só de leitura. Sem caução fica a null.
        BigDecimal depositAmount = authorizations.findReadOnlyByOperationKey(r.getDepositOperationKey())
                .map(DepositAuthorization::getAmount).orElse(null);
        return new ReservationView(r.getId(), r.getStatus().name(), r.getBicycle().getFleetId(),
                new HubView(r.getHub().getIdentifier(), r.getHub().getName()), r.getCreatedAt(), r.getExpiresAt(),
                r.getReservationFeeAmount(), depositStatus,
                r.getPricePerKm(), depositAmount);
    }
}
