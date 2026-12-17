package pt.ua.tqs.mober.fleet;

import io.swagger.v3.oas.annotations.media.Schema;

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

	@Schema(description = "Viagem concluída")
	record CompletedRideView(
			@Schema(description = "Identificador da viagem") Long id,
			@Schema(description = "Início da viagem") Instant startedAt,
			@Schema(description = "Fim da viagem") Instant endedAt,
			@Schema(description = "Bicicleta usada") String bicycleFleetId,
			@Schema(description = "Hub de levantamento") RideHubView pickupHub,
			@Schema(description = "Hub de devolução") RideHubView returnHub,
			@Schema(description = "Distância percorrida em km") BigDecimal distanceKm,
			@Schema(description = "Preço por quilómetro aplicado, em euros") BigDecimal pricePerKm,
			@Schema(description = "Multa por atraso, em euros") BigDecimal lateFeeAmount,
			@Schema(description = "Taxa de reserva descontada no total, em euros") BigDecimal reservationFeeApplied,
			@Schema(description = "Custo total da viagem, em euros") BigDecimal totalCost,
			@Schema(description = "Estado do último pagamento: SUCCEEDED ou FAILED") String paymentStatus,
			@Schema(description = "Estado da caução: AUTHORIZED, RELEASED, CAPTURED ou NONE") String depositStatus,
			@Schema(description = "Valor da caução, em euros") BigDecimal depositAmount) {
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
		RideHubView pickupHub = null;
		RideHubView returnHub = null;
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

	private static RideHubView toHubView(Hub hub) {
		return hub == null ? null : new RideHubView(hub.getIdentifier(), hub.getName());
	}

	private static BigDecimal scaleOrZero(BigDecimal value) {
		return (value != null ? value : BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP);
	}
}
