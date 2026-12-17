package pt.ua.tqs.mober.fleet;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import pt.ua.tqs.mober.user.Role;
import pt.ua.tqs.mober.user.User;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RideHistoryServiceTest {

	private static final Instant START = Instant.parse("2026-12-10T10:00:00Z");
	private static final Instant MID = Instant.parse("2026-12-10T10:20:00Z");
	private static final Instant END = Instant.parse("2026-12-10T10:45:00Z");

	@Mock
	UsageRepository usages;

	@Mock
	UsagePeriodRepository periods;

	@Mock
	PaymentRepository payments;

	@Mock
	DepositAuthorizationRepository deposits;

	@InjectMocks
	RideHistoryService service;

	@Test
	void returnsEmptyListAndSkipsBatchQueriesWhenNoCompletedUsagesExist() {
		when(usages.findByUserIdAndStatusOrderByEndedAtDescIdDesc(1L, Usage.Status.CONCLUIDA))
				.thenReturn(List.of());

		assertThat(service.historyForUser(1L)).isEmpty();
		verifyNoInteractions(periods, payments, deposits);
	}

	@Test
	void aggregatesMultiPeriodBikeSwapAndBatchLoadsDependencies() {
		User courier = userWithId(1L);
		Hub hubA = new Hub("hub-a", "Hub A", BigDecimal.ZERO, BigDecimal.ZERO, 4);
		Hub hubB = new Hub("hub-b", "Hub B", BigDecimal.ONE, BigDecimal.ONE, 4);
		Hub hubC = new Hub("hub-c", "Hub C", BigDecimal.TEN, BigDecimal.TEN, 4);
		Bicycle bike1 = new Bicycle("bike-1", hubA);
		Bicycle bike2 = new Bicycle("bike-2", hubB);

		Usage usage = new Usage(courier, START, Duration.ofHours(10),
				new BigDecimal("0.070"), new BigDecimal("2.00"), new BigDecimal("1.00"), "dep-1");
		ReflectionTestUtils.setField(usage, "id", 10L);
		usage.end(END, new BigDecimal("0.50"), new BigDecimal("3.25"), "ret-1");

		UsagePeriod p1 = new UsagePeriod(usage, bike1, null, hubA, START);
		p1.addDistanceKm(new BigDecimal("1.234"));
		p1.end(MID, hubB);

		UsagePeriod p2 = new UsagePeriod(usage, bike2, null, hubB, MID);
		p2.addDistanceKm(new BigDecimal("2.345"));
		p2.end(END, hubC);

		Payment failed = new Payment("k1", courier, usage, null, Payment.Type.RIDE_CHARGE,
				new BigDecimal("2.25"), Payment.Status.FAILED, "Falhou", END.minusSeconds(30));
		Payment succeeded = new Payment("k2", courier, usage, null, Payment.Type.RIDE_CHARGE,
				new BigDecimal("2.25"), Payment.Status.SUCCEEDED, null, END);

		DepositAuthorization deposit = new DepositAuthorization("dep-1", courier, new BigDecimal("10.00"), START);
		deposit.release(END);

		when(usages.findByUserIdAndStatusOrderByEndedAtDescIdDesc(1L, Usage.Status.CONCLUIDA))
				.thenReturn(List.of(usage));
		when(periods.findWithDetailsByUsageIdsOrderByStartedAtAscIdAsc(List.of(10L)))
				.thenReturn(List.of(p1, p2));
		when(payments.findByUsageIdInOrderByCreatedAtDescIdDesc(List.of(10L)))
				.thenReturn(List.of(succeeded, failed));
		when(deposits.findByOperationKeyIn(Set.of("dep-1")))
				.thenReturn(List.of(deposit));

		List<RideHistoryService.CompletedRideView> result = service.historyForUser(1L);

		assertThat(result).hasSize(1);
		RideHistoryService.CompletedRideView view = result.getFirst();
		assertThat(view.id()).isEqualTo(10L);
		assertThat(view.startedAt()).isEqualTo(START);
		assertThat(view.endedAt()).isEqualTo(END);
		assertThat(view.bicycleFleetId()).isEqualTo("bike-2");
		assertThat(view.pickupHub()).isEqualTo(new RideService.HubView("hub-a", "Hub A"));
		assertThat(view.returnHub()).isEqualTo(new RideService.HubView("hub-c", "Hub C"));
		assertThat(view.distanceKm()).isEqualByComparingTo("3.58");
		assertThat(view.pricePerKm()).isEqualByComparingTo("0.070");
		assertThat(view.lateFeeAmount()).isEqualByComparingTo("0.50");
		assertThat(view.reservationFeeApplied()).isEqualByComparingTo("1.00");
		assertThat(view.totalCost()).isEqualByComparingTo("3.25");
		assertThat(view.paymentStatus()).isEqualTo("SUCCEEDED");
		assertThat(view.depositStatus()).isEqualTo("RELEASED");
		assertThat(view.depositAmount()).isEqualByComparingTo("10.00");

		verify(periods).findWithDetailsByUsageIdsOrderByStartedAtAscIdAsc(List.of(10L));
		verify(payments).findByUsageIdInOrderByCreatedAtDescIdDesc(List.of(10L));
		verify(deposits).findByOperationKeyIn(Set.of("dep-1"));
	}

	@Test
	void handlesZeroPeriodsFaultClosedNullMonetaryFieldsAndMissingDeposit() {
		User courier = userWithId(2L);
		Usage zeroPeriodUsage = new Usage(courier, START, Duration.ofHours(10),
				new BigDecimal("0.070"), new BigDecimal("2.00"), null, null);
		ReflectionTestUtils.setField(zeroPeriodUsage, "id", 20L);
		zeroPeriodUsage.end(END); // fault-closed: lateFeeAmount = null, totalCost = null

		when(usages.findByUserIdAndStatusOrderByEndedAtDescIdDesc(2L, Usage.Status.CONCLUIDA))
				.thenReturn(List.of(zeroPeriodUsage));
		when(periods.findWithDetailsByUsageIdsOrderByStartedAtAscIdAsc(List.of(20L)))
				.thenReturn(List.of());
		when(payments.findByUsageIdInOrderByCreatedAtDescIdDesc(List.of(20L)))
				.thenReturn(List.of());

		List<RideHistoryService.CompletedRideView> result = service.historyForUser(2L);

		assertThat(result).hasSize(1);
		RideHistoryService.CompletedRideView view = result.getFirst();
		assertThat(view.bicycleFleetId()).isNull();
		assertThat(view.pickupHub()).isNull();
		assertThat(view.returnHub()).isNull();
		assertThat(view.distanceKm()).isEqualByComparingTo("0.00");
		assertThat(view.lateFeeAmount()).isEqualByComparingTo("0.00");
		assertThat(view.reservationFeeApplied()).isEqualByComparingTo("0.00");
		assertThat(view.totalCost()).isEqualByComparingTo("0.00");
		assertThat(view.paymentStatus()).isEqualTo("SUCCEEDED");
		assertThat(view.depositStatus()).isEqualTo("NONE");
		assertThat(view.depositAmount()).isEqualByComparingTo("0.00");

		verifyNoInteractions(deposits);
	}

	@Test
	void fallsBackToNoneWhenDepositOperationKeyIsNotFound() {
		User courier = userWithId(3L);
		Usage usage = new Usage(courier, START, Duration.ofHours(10),
				new BigDecimal("0.070"), new BigDecimal("2.00"), BigDecimal.ZERO, "missing-dep");
		ReflectionTestUtils.setField(usage, "id", 30L);
		usage.end(END, BigDecimal.ZERO, new BigDecimal("1.20"), "ret-30");

		Payment failed = new Payment("k30", courier, usage, null, Payment.Type.RIDE_CHARGE,
				new BigDecimal("1.20"), Payment.Status.FAILED, "Recusado", END);

		when(usages.findByUserIdAndStatusOrderByEndedAtDescIdDesc(3L, Usage.Status.CONCLUIDA))
				.thenReturn(List.of(usage));
		when(periods.findWithDetailsByUsageIdsOrderByStartedAtAscIdAsc(List.of(30L)))
				.thenReturn(List.of());
		when(payments.findByUsageIdInOrderByCreatedAtDescIdDesc(List.of(30L)))
				.thenReturn(List.of(failed));
		when(deposits.findByOperationKeyIn(Set.of("missing-dep")))
				.thenReturn(List.of());

		List<RideHistoryService.CompletedRideView> result = service.historyForUser(3L);

		assertThat(result).hasSize(1);
		RideHistoryService.CompletedRideView view = result.getFirst();
		assertThat(view.paymentStatus()).isEqualTo("FAILED");
		assertThat(view.depositStatus()).isEqualTo("NONE");
		assertThat(view.depositAmount()).isEqualByComparingTo("0.00");
	}

	private static User userWithId(Long id) {
		User user = new User("Estafeta", "estafeta-" + id + "@mober.test", "hash", Role.COURIER);
		ReflectionTestUtils.setField(user, "id", id);
		return user;
	}
}
