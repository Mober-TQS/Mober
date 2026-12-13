package pt.ua.tqs.mober.fleet;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import pt.ua.tqs.mober.user.User;
import pt.ua.tqs.mober.user.UserRepository;

@Service
class RideReturnService {

    private static final BigDecimal DEFAULT_PRICE_PER_KM = new BigDecimal("0.07");
    private static final BigDecimal DEFAULT_LATE_FEE_PER_HOUR = new BigDecimal("2.00");

    private final UserRepository users;
    private final UsageRepository rides;
    private final UsagePeriodRepository periods;
    private final BicycleRepository bicycles;
    private final HubRepository hubs;
    private final PaymentService paymentService;
    private final PaymentRepository paymentRepository;
    private final SimulatedDepositService deposits;
    private final DepositAuthorizationRepository depositRepository;
    private final Clock clock;

    RideReturnService(UserRepository users, UsageRepository rides, UsagePeriodRepository periods,
                      BicycleRepository bicycles, HubRepository hubs, PaymentService paymentService,
                      PaymentRepository paymentRepository, SimulatedDepositService deposits,
                      DepositAuthorizationRepository depositRepository, Clock clock) {
        this.users = users;
        this.rides = rides;
        this.periods = periods;
        this.bicycles = bicycles;
        this.hubs = hubs;
        this.paymentService = paymentService;
        this.paymentRepository = paymentRepository;
        this.deposits = deposits;
        this.depositRepository = depositRepository;
        this.clock = clock;
    }

    @Transactional
    RideReturnSummaryView returnRide(Long userId, String hubId, String idempotencyKey) {
        User user = users.findByIdForUpdate(userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED));

        String key = normalizeKey(idempotencyKey);
        if (key != null) {
            Optional<Usage> existing = rides.findByReturnIdempotencyKey(key);
            if (existing.isPresent()) {
                Usage cached = existing.get();
                if (!cached.getUser().getId().equals(userId)) {
                    throw new RideConflict("IDEMPOTENCY_KEY_CONFLICT", "A chave de idempotência pertence a outro utilizador.");
                }
                return buildSummaryView(cached);
            }
        }

        Usage usage = rides.findByActiveUserId(userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Não tens nenhuma viagem ativa."));
        UsagePeriod openPeriod = periods.findByActiveUsageId(usage.getId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Não existe período de utilização ativo."));

        // Ordem de bloqueio: bicicleta antes do hub para evitar deadlocks.
        Bicycle bicycle = bicycles.findByFleetIdForUpdate(openPeriod.getBicycle().getFleetId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Bicicleta inexistente."));
        Hub returnHub = hubs.findByIdentifierForUpdate(hubId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Hub de destino inexistente."));

        if (!returnHub.isActive()) {
            throw new RideConflict("HUB_INACTIVE", "O hub de destino está inativo.");
        }
        if (bicycles.countByCurrentHub(returnHub) >= returnHub.getCapacity()) {
            throw new RideConflict("HUB_FULL", "O hub de destino está cheio.");
        }

        Instant now = clock.instant();
        openPeriod.end(now, returnHub);
        bicycle.clearLastPosition();
        bicycle.setCurrentHub(returnHub);
        bicycle.setStatus(BicycleStatus.DISPONIVEL);

        List<UsagePeriod> allPeriods = periods.findByUsageId(usage.getId());
        BigDecimal rawDistanceKm = allPeriods.stream()
                .map(UsagePeriod::getDistanceKm)
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        BigDecimal pricePerKm = usage.getPricePerKm() != null ? usage.getPricePerKm() : DEFAULT_PRICE_PER_KM;
        BigDecimal lateFeePerHour = usage.getLateFeePerHour() != null ? usage.getLateFeePerHour() : DEFAULT_LATE_FEE_PER_HOUR;

        BigDecimal distanceCost = rawDistanceKm.multiply(pricePerKm).setScale(2, RoundingMode.HALF_UP);
        BigDecimal lateFee = computeLateFee(usage.getReturnDueAt(), now, lateFeePerHour);
        BigDecimal totalCost = distanceCost.add(lateFee).setScale(2, RoundingMode.HALF_UP);
        BigDecimal feePaid = usage.getReservationFeePaid() != null ? usage.getReservationFeePaid() : BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);

        usage.end(now, lateFee, totalCost, key);

        String paymentKey = key != null ? "return:" + key : null;
        int cmp = totalCost.compareTo(feePaid);
        if (cmp > 0) {
            BigDecimal toCharge = totalCost.subtract(feePaid).setScale(2, RoundingMode.HALF_UP);
            Payment charge = paymentService.chargeRide(user, usage, toCharge, paymentKey);
            if (charge.getStatus() == Payment.Status.SUCCEEDED && usage.getDepositOperationKey() != null) {
                deposits.release(usage.getDepositOperationKey());
            }
        } else if (cmp < 0) {
            BigDecimal toRefund = feePaid.subtract(totalCost).setScale(2, RoundingMode.HALF_UP);
            Payment refund = paymentService.refundReservationDifference(user, usage, toRefund, paymentKey);
            if (refund.getStatus() == Payment.Status.SUCCEEDED && usage.getDepositOperationKey() != null) {
                deposits.release(usage.getDepositOperationKey());
            }
        } else if (usage.getDepositOperationKey() != null) {
            deposits.release(usage.getDepositOperationKey());
        }

        return buildSummaryView(usage);
    }

    @Transactional
    RideReturnSummaryView retryPayment(Long userId, String idempotencyKey) {
        User user = users.findByIdForUpdate(userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED));

        String key = normalizeKey(idempotencyKey);
        if (key != null) {
            Optional<Payment> existing = paymentRepository.findByIdempotencyKey(key);
            if (existing.isPresent()) {
                Payment p = existing.get();
                if (!p.getUser().getId().equals(userId)) {
                    throw new RideConflict("IDEMPOTENCY_KEY_CONFLICT", "A chave de idempotência pertence a outro utilizador.");
                }
                if (p.getUsage() != null) {
                    return buildSummaryView(p.getUsage());
                }
            }
        }

        Payment failed = paymentRepository.findFirstByUserIdAndTypeAndStatusOrderByCreatedAtDescIdDesc(
                        userId, Payment.Type.RIDE_CHARGE, Payment.Status.FAILED)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Não existe nenhum pagamento pendente."));

        Usage usage = failed.getUsage();
        if (usage == null || paymentRepository.existsByUsageIdAndTypeAndStatus(
                usage.getId(), Payment.Type.RIDE_CHARGE, Payment.Status.SUCCEEDED)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Não existe nenhum pagamento pendente.");
        }

        Payment retry = paymentService.chargeRide(user, usage, failed.getAmount(), key);
        if (retry.getStatus() == Payment.Status.SUCCEEDED && usage.getDepositOperationKey() != null) {
            deposits.release(usage.getDepositOperationKey());
        }
        return buildSummaryView(usage);
    }

    private RideReturnSummaryView buildSummaryView(Usage usage) {
        BigDecimal rawDistanceKm = periods.findByUsageId(usage.getId()).stream()
                .map(UsagePeriod::getDistanceKm)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal distanceKm = rawDistanceKm.setScale(2, RoundingMode.HALF_UP);
        BigDecimal pricePerKm = usage.getPricePerKm() != null ? usage.getPricePerKm() : DEFAULT_PRICE_PER_KM;
        BigDecimal lateFeeAmount = usage.getLateFeeAmount() != null
                ? usage.getLateFeeAmount().setScale(2, RoundingMode.HALF_UP)
                : BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        BigDecimal reservationFeeApplied = usage.getReservationFeePaid() != null
                ? usage.getReservationFeePaid().setScale(2, RoundingMode.HALF_UP)
                : BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        BigDecimal totalCost = usage.getTotalCost() != null
                ? usage.getTotalCost().setScale(2, RoundingMode.HALF_UP)
                : BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);

        BigDecimal chargedAmount = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        BigDecimal refundedAmount = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        String paymentStatus = "SUCCEEDED";

        List<Payment> usagePayments = paymentRepository.findByUsageIdOrderByCreatedAtDescIdDesc(usage.getId());
        if (!usagePayments.isEmpty()) {
            Payment latest = usagePayments.get(0);
            paymentStatus = latest.getStatus().name();
            if (latest.getStatus() == Payment.Status.SUCCEEDED) {
                if (latest.getType() == Payment.Type.RIDE_CHARGE) {
                    chargedAmount = latest.getAmount().setScale(2, RoundingMode.HALF_UP);
                } else if (latest.getType() == Payment.Type.RESERVATION_REFUND) {
                    refundedAmount = latest.getAmount().setScale(2, RoundingMode.HALF_UP);
                }
            }
        }

        String depositStatus = usage.getDepositOperationKey() != null
                ? depositRepository.findReadOnlyByOperationKey(usage.getDepositOperationKey())
                        .map(d -> d.getStatus().name())
                        .orElse("NONE")
                : "NONE";

        return new RideReturnSummaryView(
                usage.getId(),
                distanceKm,
                pricePerKm,
                lateFeeAmount,
                reservationFeeApplied,
                totalCost,
                chargedAmount,
                refundedAmount,
                depositStatus,
                paymentStatus);
    }

    static BigDecimal computeLateFee(Instant returnDueAt, Instant endedAt, BigDecimal lateFeePerHour) {
        if (!endedAt.isAfter(returnDueAt)) {
            return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        }
        long overdueSeconds = Duration.between(returnDueAt, endedAt).getSeconds();
        long overdueHours = (overdueSeconds + 3599) / 3600;
        return lateFeePerHour.multiply(BigDecimal.valueOf(overdueHours)).setScale(2, RoundingMode.HALF_UP);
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
