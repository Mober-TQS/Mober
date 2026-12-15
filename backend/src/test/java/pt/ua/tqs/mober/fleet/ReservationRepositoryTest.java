package pt.ua.tqs.mober.fleet;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import pt.ua.tqs.mober.pricing.Pricing;
import pt.ua.tqs.mober.pricing.PricingService;
import pt.ua.tqs.mober.user.Role;
import pt.ua.tqs.mober.user.User;
import pt.ua.tqs.mober.user.UserRepository;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@DataJpaTest
class ReservationRepositoryTest {
    private static final Instant NOW = Instant.parse("2026-12-07T10:00:00Z");
    @Autowired ReservationRepository reservations;
    @Autowired BicycleRepository bicycles;
    @Autowired HubRepository hubs;
    @Autowired UserRepository users;
    @Autowired PaymentRepository payments;
    @Autowired DepositAuthorizationRepository deposits;
    @Autowired EntityManager entityManager;
    User courier;
    Bicycle bike;

    ReservationService serviceAt(Instant time) {
        Clock clock = Clock.fixed(time, ZoneOffset.UTC);
        var depositService = new SimulatedDepositService(deposits, clock, users);
        var paymentService = new PaymentService(payments, deposits, users, new SimulatedPaymentGateway(), clock);
        return new ReservationService(reservations, bicycles, users, new FleetProperties(new BigDecimal("75")),
                clock, entityManager, paymentService, payments, depositService, fixedPricing(), deposits,
                new BigDecimal("5.00"));
    }

    /** As tarifas em vigor não são o que estes testes verificam. */
    private static PricingService fixedPricing() {
        PricingService pricing = mock(PricingService.class);
        when(pricing.confirm(any(), any()))
                .thenReturn(new Pricing(new BigDecimal("10.00"), new BigDecimal("0.07")));
        return pricing;
    }

    @BeforeEach
    void setup() {
        courier = users.saveAndFlush(new User("Courier", "courier@example.org", "hash", Role.COURIER));
        Hub hub = hubs.saveAndFlush(new Hub("central", "Central", new BigDecimal("40.0"), new BigDecimal("-8.0"), 4));
        bike = new Bicycle("bike-1", hub);
        bike.setBatteryPercent(new BigDecimal("75"));
        bicycles.saveAndFlush(bike);
    }

    @Test
    void reservesAndExpiresAtTheExactDeadline() {
        var created = serviceAt(NOW).create(courier.getId(), "bike-1");
        assertThat(created.expiresAt()).isEqualTo(NOW.plusSeconds(1800));
        assertThat(bike.getStatus()).isEqualTo(BicycleStatus.RESERVADA);
        assertThat(serviceAt(NOW.plusSeconds(1799)).active(courier.getId())).isPresent();
        assertThat(serviceAt(NOW.plusSeconds(1800)).active(courier.getId())).isEmpty();
        entityManager.flush();
        serviceAt(NOW.plusSeconds(1800)).expire(created.id());
        entityManager.flush();
        assertThat(bike.getStatus()).isEqualTo(BicycleStatus.DISPONIVEL);
        assertThat(reservations.findById(created.id()).orElseThrow().getStatus()).isEqualTo(Reservation.Status.EXPIRADA);
        assertThat(serviceAt(NOW.plusSeconds(1801)).create(courier.getId(), "bike-1").status()).isEqualTo("ATIVA");
    }

    @Test
    void rejectsAnotherActiveReservationAndIneligibleBicycle() {
        serviceAt(NOW).create(courier.getId(), "bike-1");
        assertThatThrownBy(() -> serviceAt(NOW).create(courier.getId(), "bike-1"))
                .isInstanceOf(ReservationConflict.class).hasMessageContaining("reserva ativa");
        User other = users.saveAndFlush(new User("Other", "other@example.org", "hash", Role.COURIER));
        assertThatThrownBy(() -> serviceAt(NOW).create(other.getId(), "bike-1"))
                .isInstanceOf(ReservationConflict.class).hasMessageContaining("elegível");
    }

    @Test
    void rejectsBatteryBelowThreshold() {
        bike.setBatteryPercent(new BigDecimal("74"));
        assertThatThrownBy(() -> serviceAt(NOW).create(courier.getId(), "bike-1"))
                .isInstanceOf(ReservationConflict.class);
    }
}
