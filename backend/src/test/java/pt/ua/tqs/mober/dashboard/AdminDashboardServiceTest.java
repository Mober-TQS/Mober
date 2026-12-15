package pt.ua.tqs.mober.dashboard;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;

import pt.ua.tqs.mober.dashboard.AdminDashboardService.Dashboard;
import pt.ua.tqs.mober.fleet.BicycleStatus;
import pt.ua.tqs.mober.fleet.FleetStatistics;
import pt.ua.tqs.mober.fleet.FleetStatistics.StatusCounts;
import pt.ua.tqs.mober.fleet.FleetStatistics.TelemetryFreshness;
import pt.ua.tqs.mober.maintenance.TicketStatistics;
import pt.ua.tqs.mober.maintenance.TicketStatistics.TicketCounts;
import pt.ua.tqs.mober.maintenance.TicketStatus;
import pt.ua.tqs.mober.telemetry.BrokerConnection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

/**
 * Como o painel junta os módulos (BR-DASH-03 a BR-DASH-05): o limite do "sem sinal" e o estado do broker. As contas
 * de cada módulo estão nos testes desse módulo.
 */
@ExtendWith(MockitoExtension.class)
class AdminDashboardServiceTest {

	private static final Instant NOW = Instant.parse("2026-12-12T10:00:00Z");
	private static final Instant LAST_READING = NOW.minusSeconds(2);
	/** 15 bicicletas ativas, como no exemplo da especificação. */
	private static final StatusCounts FLEET = new StatusCounts(Map.of(BicycleStatus.DISPONIVEL, 12L), 15, 0.8);
	private static final TicketCounts TICKETS = new TicketCounts(Map.of(TicketStatus.CONCLUIDO, 42L), 50, 0.84);

	@Mock
	FleetStatistics fleet;

	@Mock
	TicketStatistics tickets;

	@Mock
	ObjectProvider<BrokerConnection> brokerProvider;

	@Mock
	BrokerConnection broker;

	private AdminDashboardService service;

	@BeforeEach
	void setUp() {
		service = new AdminDashboardService(fleet, tickets, brokerProvider, Clock.fixed(NOW, ZoneOffset.UTC),
				Duration.ofSeconds(60));
	}

	@Test
	void bicyclesWithoutAReadingInTheLastStaleAfterPeriodDegradeTheTelemetry() {
		givenBroker(true);
		when(fleet.countByStatus()).thenReturn(FLEET);
		// Só responde ao limite certo (agora − 60 s); com outro limite o Mockito devolvia null e o teste falhava
		when(fleet.telemetryFreshness(NOW.minusSeconds(60))).thenReturn(new TelemetryFreshness(LAST_READING, 2));
		when(tickets.countByStatus()).thenReturn(TICKETS);

		Dashboard dashboard = service.snapshot();

		assertThat(dashboard.generatedAt()).isEqualTo(NOW);
		assertThat(dashboard.fleet()).isEqualTo(FLEET);
		assertThat(dashboard.tickets()).isEqualTo(TICKETS);
		assertThat(dashboard.platform().mqttBroker()).isEqualTo(ServiceStatus.UP);
		assertThat(dashboard.platform().telemetry()).isEqualTo(
				new AdminDashboardService.Telemetry(TelemetryStatus.DEGRADADO, LAST_READING, 2, 60));
	}

	@Test
	void aDisconnectedBrokerIsDownAndTheTelemetryFailsEvenWithEveryBicycleReporting() {
		givenBroker(false);
		givenHealthyDatabase();

		Dashboard dashboard = service.snapshot();

		assertThat(dashboard.platform().mqttBroker()).isEqualTo(ServiceStatus.DOWN);
		assertThat(dashboard.platform().telemetry().status()).isEqualTo(TelemetryStatus.FALHA);
	}

	@Test
	void withoutAConfiguredBrokerItIsDisabledAndTheTelemetryFails() {
		when(brokerProvider.getIfAvailable()).thenReturn(null);
		givenHealthyDatabase();

		Dashboard dashboard = service.snapshot();

		assertThat(dashboard.platform().mqttBroker()).isEqualTo(ServiceStatus.DESATIVADO);
		assertThat(dashboard.platform().telemetry().status()).isEqualTo(TelemetryStatus.FALHA);
	}

	private void givenBroker(boolean connected) {
		when(brokerProvider.getIfAvailable()).thenReturn(broker);
		when(broker.isConnected()).thenReturn(connected);
	}

	/** Todas as bicicletas ativas com sinal. */
	private void givenHealthyDatabase() {
		when(fleet.countByStatus()).thenReturn(FLEET);
		when(fleet.telemetryFreshness(NOW.minusSeconds(60))).thenReturn(new TelemetryFreshness(LAST_READING, 0));
		when(tickets.countByStatus()).thenReturn(TICKETS);
	}
}
