package pt.ua.tqs.mober.fleet;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jpa.test.autoconfigure.TestEntityManager;

import pt.ua.tqs.mober.pricing.Pricing;
import pt.ua.tqs.mober.pricing.PricingService;
import pt.ua.tqs.mober.user.Role;
import pt.ua.tqs.mober.user.User;
import pt.ua.tqs.mober.user.UserRepository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** O que o levantamento e o fim da viagem deixam gravado (BR-EST08-02 e BR-EST08-07). */
@DataJpaTest
class UsageRepositoryTest {

	private static final Instant NOW = Instant.parse("2026-12-10T10:00:00Z");

	@Autowired
	UsageRepository usages;

	@Autowired
	UsagePeriodRepository periods;

	@Autowired
	ReservationRepository reservations;

	@Autowired
	BicycleRepository bicycles;

	@Autowired
	UserRepository users;

	@Autowired
	TestEntityManager entityManager;

    @Autowired PickupAttemptRepository attempts;
    @Autowired PickupCommandRepository commands;
    @Autowired DepositAuthorizationRepository deposits;

	private User courier;
	private Hub hub;
	private Long reservationId;

	@BeforeEach
	void aReservedBicycle() {
		courier = entityManager.persist(new User("André", "andre@mober.test", "hash", Role.COURIER));
		hub = entityManager.persist(new Hub("hub-forum", "Fórum", new BigDecimal("40.6"), new BigDecimal("-8.6"), 3));
		Bicycle bicycle = entityManager.persist(new Bicycle("mober-bike-0001", hub));
		reservationId = entityManager.persist(new Reservation(courier, bicycle, NOW, new BigDecimal("0.07"))).getId();
		bicycle.setStatus(BicycleStatus.RESERVADA);
		bicycle.setBatteryPercent(new BigDecimal("90"));
		entityManager.flush();
		entityManager.clear();
	}

	@Test
	void pickingUpSavesTheUsageAndItsPeriodFreesTheSlotAndFulfilsTheReservation() {
		pickUp();

		Usage usage = usages.findByActiveUserId(courier.getId()).orElseThrow();
		assertThat(usage.getStatus()).isEqualTo(Usage.Status.ATIVA);
		assertThat(usage.getStartedAt()).isEqualTo(NOW);
		assertThat(usage.getReturnDueAt()).isEqualTo(NOW.plus(Duration.ofHours(10)));
		UsagePeriod period = periods.findOpenByCourier(courier.getId()).orElseThrow();
		assertThat(period.getUsage().getId()).isEqualTo(usage.getId());
		assertThat(period.getReservation().getId()).isEqualTo(reservationId);
		assertThat(period.getPickupHub().getIdentifier()).isEqualTo("hub-forum");
		assertThat(period.getBicycle().getStatus()).isEqualTo(BicycleStatus.EM_USO);
		assertThat(bicycles.countByCurrentHub(hub)).isZero();
		assertThat(reservations.findById(reservationId).orElseThrow().getStatus())
				.isEqualTo(Reservation.Status.LEVANTADA);
		assertThat(reservations.findByActiveUserId(courier.getId())).isEmpty();
	}

	@Test
	void aFaultClosesTheUsageAndThePeriodButKeepsThemInTheHistory() {
		pickUp();
		Instant reportedAt = NOW.plusSeconds(600);

		new BicycleMaintenance(bicycles, periods, users, null, reservations, mock(PaymentService.class),
				new SimulatedDepositService(deposits, Clock.fixed(reportedAt, ZoneOffset.UTC), users), mock(FaultOccurrenceRepository.class), event -> {})
				.endRideForFault(courier.getId(), reportedAt);
		entityManager.flush();
		entityManager.clear();

		assertThat(usages.findByActiveUserId(courier.getId())).isEmpty();
		assertThat(periods.findOpenByCourier(courier.getId())).isEmpty();
		assertThat(usages.findAll()).singleElement().satisfies(usage -> {
			assertThat(usage.getStatus()).isEqualTo(Usage.Status.CONCLUIDA);
			assertThat(usage.getEndedAt()).isEqualTo(reportedAt);
		});
		assertThat(periods.findAll()).singleElement()
				.satisfies(period -> assertThat(period.getEndedAt()).isEqualTo(reportedAt));
		Bicycle bicycle = bicycles.findByFleetId("mober-bike-0001").orElseThrow();
		assertThat(bicycle.getStatus()).isEqualTo(BicycleStatus.SUSPEITA_AVARIA);
		assertThat(bicycle.isFaultBlocked()).isTrue();
	}

	/** A reserva deste cenário não tem caução autorizada: o levantamento usa a que está em vigor. */
	private static PricingService pricing() {
		var pricing = mock(PricingService.class);
		when(pricing.current()).thenReturn(new Pricing(new BigDecimal("10.00"), new BigDecimal("0.07")));
		return pricing;
	}

	private void pickUp() {
		var clock = Clock.fixed(NOW, ZoneOffset.UTC);
        var properties = new UsageProperties(Duration.ofHours(10));
        var preparation = new PickupPreparationService(users, bicycles, usages, reservations, attempts,
                new FleetProperties(new BigDecimal("75")), clock, pricing(), deposits,
                new SimulatedDepositService(deposits, clock, users), entityManager.getEntityManager());
        var stages = new PickupStages(attempts, new SimulatedDepositService(deposits, clock, users), users,
                commands, clock, Duration.ofSeconds(10), 3);
        var completion = new PickupCompletionService(users, bicycles, attempts, reservations, deposits,
                usages, periods, clock, properties, new BigDecimal("2.00"), event -> {});
        var coordinator = new PickupUnlockCoordinator(stages, new PickupMqttTestConfig().confirmedUnlocks(),
                completion, new PickupCompensationService(users, bicycles, attempts,
                        new SimulatedDepositService(deposits, clock, users), reservations, event -> {}));
        new PickupRequestService(preparation, coordinator, stages)
                .start(java.util.UUID.randomUUID(), courier.getId(), "mober-bike-0001", null, null);
		entityManager.flush();
		entityManager.clear();
	}
}
