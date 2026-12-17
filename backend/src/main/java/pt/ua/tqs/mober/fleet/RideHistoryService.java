package pt.ua.tqs.mober.fleet;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
class RideHistoryService {

	private static final BigDecimal ZERO_MONEY = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);

	record CompletedRideView(
			Long id,
			Instant startedAt,
			Instant endedAt,
			String bicycleFleetId,
			RideService.HubView pickupHub,
			RideService.HubView returnHub,
			BigDecimal distanceKm,
			BigDecimal pricePerKm,
			BigDecimal lateFeeAmount,
			BigDecimal reservationFeeApplied,
			BigDecimal totalCost,
			String paymentStatus,
			String depositStatus,
			BigDecimal depositAmount) {
	}

	private final UsageRepository usages;
	private final UsagePeriodRepository periods;
	private final PaymentRepository payments;
	private final DepositAuthorizationRepository deposits;

	RideHistoryService(UsageRepository usages, UsagePeriodRepository periods,
			PaymentRepository payments, DepositAuthorizationRepository deposits) {
		this.usages = usages;
		this.periods = periods;
		this.payments = payments;
		this.deposits = deposits;
	}

	List<CompletedRideView> historyForUser(Long userId) {
		List<Usage> completedUsages = usages.findByUserIdAndStatusOrderByEndedAtDescIdDesc(
				userId, Usage.Status.CONCLUIDA);
		if (completedUsages.isEmpty()) {
			return List.of();
		}

		List<Long> usageIds = completedUsages.stream().map(Usage::getId).toList();

		Map<Long, List<UsagePeriod>> periodsByUsageId = periods
				.findWithDetailsByUsageIdsOrderByStartedAtAscIdAsc(usageIds)
				.stream()
				.collect(Collectors.groupingBy(p -> p.getUsage().getId()));

		Map<Long, String> latestPaymentStatusByUsageId = new HashMap<>();
		for (Payment payment : payments.findByUsageIdInOrderByCreatedAtDescIdDesc(usageIds)) {
			latestPaymentStatusByUsageId.putIfAbsent(payment.getUsage().getId(), payment.getStatus().name());
		}

		Set<String> operationKeys = completedUsages.stream()
				.map(Usage::getDepositOperationKey)
				.filter(Objects::nonNull)
				.collect(Collectors.toSet());
		Map<String, DepositAuthorization> depositsByKey = operationKeys.isEmpty()
				? Map.of()
				: deposits.findByOperationKeyIn(operationKeys).stream()
						.collect(Collectors.toMap(DepositAuthorization::getOperationKey, Function.identity()));

		return completedUsages.stream()
				.map(usage -> toView(
						usage,
						periodsByUsageId.getOrDefault(usage.getId(), List.of()),
						latestPaymentStatusByUsageId.get(usage.getId()),
						usage.getDepositOperationKey() == null ? null : depositsByKey.get(usage.getDepositOperationKey())))
				.toList();
	}

	private static CompletedRideView toView(Usage usage, List<UsagePeriod> ridePeriods,
			String latestPaymentStatus, DepositAuthorization deposit) {
		String bicycleFleetId = null;
		RideService.HubView pickupHub = null;
		RideService.HubView returnHub = null;
		BigDecimal distanceKm = ZERO_MONEY;

		if (!ridePeriods.isEmpty()) {
			UsagePeriod first = ridePeriods.getFirst();
			UsagePeriod last = ridePeriods.getLast();
			pickupHub = toHubView(first.getPickupHub());
			bicycleFleetId = last.getBicycle().getFleetId();
			returnHub = toHubView(last.getReturnHub());
			distanceKm = ridePeriods.stream()
					.map(UsagePeriod::getDistanceKm)
					.filter(Objects::nonNull)
					.reduce(BigDecimal.ZERO, BigDecimal::add)
					.setScale(2, RoundingMode.HALF_UP);
		}

		BigDecimal pricePerKm = usage.getPricePerKm() != null ? usage.getPricePerKm() : ZERO_MONEY;
		BigDecimal lateFeeAmount = scaleOrZero(usage.getLateFeeAmount());
		BigDecimal reservationFeeApplied = scaleOrZero(usage.getReservationFeePaid());
		BigDecimal totalCost = scaleOrZero(usage.getTotalCost());

		// Sem registo de pagamento (ex.: custo zero ou fecho por avaria), considera-se concluído.
		String paymentStatus = latestPaymentStatus != null ? latestPaymentStatus : "SUCCEEDED";

		String depositStatus = deposit != null ? deposit.getStatus().name() : "NONE";
		BigDecimal depositAmount = deposit != null ? scaleOrZero(deposit.getAmount()) : ZERO_MONEY;

		return new CompletedRideView(
				usage.getId(),
				usage.getStartedAt(),
				usage.getEndedAt(),
				bicycleFleetId,
				pickupHub,
				returnHub,
				distanceKm,
				pricePerKm,
				lateFeeAmount,
				reservationFeeApplied,
				totalCost,
				paymentStatus,
				depositStatus,
				depositAmount);
	}

	private static RideService.HubView toHubView(Hub hub) {
		return hub == null ? null : new RideService.HubView(hub.getIdentifier(), hub.getName());
	}

	private static BigDecimal scaleOrZero(BigDecimal value) {
		return (value != null ? value : BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP);
	}
}
