package pt.ua.tqs.mober.fleet;

import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import pt.ua.tqs.mober.user.User;
import pt.ua.tqs.mober.user.UserRepository;

@Service
class PaymentService {

    @Schema(description = "Movimento de pagamento do estafeta")
    record PaymentView(
            @Schema(description = "Identificador do pagamento ou da autorização da caução") Long id,
            @Schema(description = "Tipo: RESERVATION_FEE, RIDE_CHARGE ou RESERVATION_REFUND (pagamentos); DEPOSIT_HOLD, DEPOSIT_RELEASE ou DEPOSIT_CAPTURE (caução)") String type,
            @Schema(description = "Valor em euros") BigDecimal amount,
            @Schema(description = "SUCCEEDED ou FAILED nos pagamentos; AUTHORIZED, RELEASED ou CAPTURED na caução") String status,
            @Schema(description = "Quando foi registado") Instant createdAt,
            @Schema(description = "Viagem a que respeita; vazio se não respeitar a uma viagem") Long usageId,
            @Schema(description = "Reserva a que respeita; vazio se não respeitar a uma reserva") Long reservationId) { }

    private final PaymentRepository payments;
    private final DepositAuthorizationRepository deposits;
    private final UserRepository users;
    private final SimulatedPaymentGateway gateway;
    private final Clock clock;

    PaymentService(PaymentRepository payments, DepositAuthorizationRepository deposits,
                   UserRepository users, SimulatedPaymentGateway gateway, Clock clock) {
        this.payments = payments;
        this.deposits = deposits;
        this.users = users;
        this.gateway = gateway;
        this.clock = clock;
    }

    @Transactional
    Payment chargeReservationFee(User user, Reservation reservation, BigDecimal amount, String idempotencyKey) {
        return processCharge(user, null, reservation, Payment.Type.RESERVATION_FEE, amount, idempotencyKey,
                "Taxa de reserva");
    }

    @Transactional
    Payment chargeRide(User user, Usage usage, BigDecimal amount, String idempotencyKey) {
        return processCharge(user, usage, null, Payment.Type.RIDE_CHARGE, amount, idempotencyKey,
                "Cobrança de viagem");
    }

    @Transactional
    Payment refundReservationDifference(User user, Usage usage, BigDecimal amount, String idempotencyKey) {
        return processRefund(user, usage, null, amount, idempotencyKey, "Reembolso de diferença da taxa de reserva");
    }

    @Transactional
    Payment refundReservationFee(User user, Reservation reservation, BigDecimal amount, String idempotencyKey) {
        return processRefund(user, null, reservation, amount, idempotencyKey, "Reembolso da taxa de reserva");
    }

    private Payment processRefund(User user, Usage usage, Reservation reservation, BigDecimal amount,
                                  String idempotencyKey, String description) {
        String key = normalizeKey(idempotencyKey);
        BigDecimal scaled = amount.setScale(2, RoundingMode.HALF_UP);
        Optional<Payment> existing = findIdempotent(key, user, usage, reservation,
                Payment.Type.RESERVATION_REFUND, scaled);
        if (existing.isPresent()) {
            return existing.get();
        }
        User lockedUser = users.findByIdForUpdate(user.getId())
                .orElseThrow(() -> new IllegalArgumentException("Utilizador inexistente."));
        SimulatedPaymentGateway.Result result = gateway.refund(lockedUser, scaled, description);
        Payment.Status status = result.succeeded() ? Payment.Status.SUCCEEDED : Payment.Status.FAILED;
        return payments.saveAndFlush(new Payment(key, lockedUser, usage, reservation,
                Payment.Type.RESERVATION_REFUND, scaled, status, result.failureReason(), clock.instant()));
    }

    @Transactional(readOnly = true)
    List<PaymentView> historyForUser(Long userId) {
        List<PaymentView> result = new ArrayList<>();
        for (Payment p : payments.findByUserIdOrderByCreatedAtDescIdDesc(userId)) {
            result.add(new PaymentView(
                    p.getId(),
                    p.getType().name(),
                    p.getAmount(),
                    p.getStatus().name(),
                    p.getCreatedAt(),
                    p.getUsage() != null ? p.getUsage().getId() : null,
                    p.getReservation() != null ? p.getReservation().getId() : null));
        }
        for (DepositAuthorization d : deposits.findByUserIdOrderByAuthorizedAtDesc(userId)) {
            result.add(new PaymentView(
                    d.getId(),
                    "DEPOSIT_HOLD",
                    d.getAmount(),
                    d.getStatus().name(),
                    d.getAuthorizedAt(),
                    null,
                    null));
            if (d.getReleasedAt() != null) {
                result.add(new PaymentView(
                        d.getId(),
                        "DEPOSIT_RELEASE",
                        d.getAmount(),
                        "RELEASED",
                        d.getReleasedAt(),
                        null,
                        null));
            }
            if (d.getCapturedAt() != null) {
                result.add(new PaymentView(
                        d.getId(),
                        "DEPOSIT_CAPTURE",
                        d.getAmount(),
                        "CAPTURED",
                        d.getCapturedAt(),
                        null,
                        null));
            }
        }
        result.sort(Comparator.comparing(PaymentView::createdAt).reversed());
        return result;
    }

    private Payment processCharge(User user, Usage usage, Reservation reservation, Payment.Type type,
                                  BigDecimal amount, String idempotencyKey, String description) {
        String key = normalizeKey(idempotencyKey);
        BigDecimal scaled = amount.setScale(2, RoundingMode.HALF_UP);
        Optional<Payment> existing = findIdempotent(key, user, usage, reservation, type, scaled);
        if (existing.isPresent()) {
            return existing.get();
        }
        User lockedUser = users.findByIdForUpdate(user.getId())
                .orElseThrow(() -> new IllegalArgumentException("Utilizador inexistente."));
        SimulatedPaymentGateway.Result result = gateway.charge(lockedUser, scaled, description);
        Payment.Status status = result.succeeded() ? Payment.Status.SUCCEEDED : Payment.Status.FAILED;
        return payments.saveAndFlush(new Payment(key, lockedUser, usage, reservation,
                type, scaled, status, result.failureReason(), clock.instant()));
    }

    /**
     * Repetição com a mesma chave: só devolve o pagamento já feito se for o mesmo pedido (utilizador, tipo,
     * utilização, reserva e montante). A reserva só é comparada quando é indicada, porque a taxa de reserva é
     * cobrada antes de a reserva existir e só depois lhe fica associada.
     */
    private Optional<Payment> findIdempotent(String key, User user, Usage usage, Reservation reservation,
                                             Payment.Type type, BigDecimal scaledAmount) {
        if (key == null) {
            return Optional.empty();
        }
        Optional<Payment> existing = payments.findByIdempotencyKey(key);
        if (existing.isEmpty()) {
            return existing;
        }
        Payment payment = existing.get();
        if (!payment.getUser().getId().equals(user.getId())) {
            throw conflict(type, "A chave de idempotência já pertence a outro utilizador.");
        }
        boolean samePayment = payment.getType() == type
                && Objects.equals(payment.getUsage() != null ? payment.getUsage().getId() : null,
                        usage != null ? usage.getId() : null)
                && (reservation == null || (payment.getReservation() != null
                        && payment.getReservation().getId().equals(reservation.getId())))
                && payment.getAmount().compareTo(scaledAmount) == 0;
        if (!samePayment) {
            throw conflict(type, "A chave de idempotência já foi usada noutro pedido.");
        }
        return existing;
    }

    /** A taxa de reserva é cobrada pelo fluxo de reservas; as restantes operações pelo fluxo de viagens. */
    private static RuntimeException conflict(Payment.Type type, String message) {
        if (type == Payment.Type.RESERVATION_FEE) {
            return new ReservationConflict("IDEMPOTENCY_KEY_CONFLICT", message);
        }
        return new RideConflict("IDEMPOTENCY_KEY_CONFLICT", message);
    }

    private static String normalizeKey(String key) {
        if (key == null || key.isBlank()) {
            return null;
        }
        String trimmed = key.strip();
        if (trimmed.length() > 128) {
            throw new IllegalArgumentException("A chave de idempotência excede 128 caracteres.");
        }
        return trimmed;
    }
}
