package pt.ua.tqs.mober.dashboard;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionException;

import pt.ua.tqs.mober.fleet.FleetStatistics;
import pt.ua.tqs.mober.fleet.FleetStatistics.StatusCounts;
import pt.ua.tqs.mober.fleet.FleetStatistics.TelemetryFreshness;
import pt.ua.tqs.mober.maintenance.TicketStatistics;
import pt.ua.tqs.mober.maintenance.TicketStatistics.TicketCounts;
import pt.ua.tqs.mober.telemetry.BrokerConnection;

/**
 * Painel global do administrador (US-ADM-05): junta os indicadores da frota, dos tickets e da telemetria, cada um
 * lido através da fachada do seu módulo. Só lê.
 */
@Service
public class AdminDashboardService {

	private static final Logger LOG = LoggerFactory.getLogger(AdminDashboardService.class);

	/**
	 * Resposta do painel. Com a base de dados em baixo, {@code fleet}, {@code tickets} e {@code platform.telemetry}
	 * ficam vazios: não há como os calcular.
	 */
	public record Dashboard(Instant generatedAt, StatusCounts fleet, Platform platform, TicketCounts tickets) {
	}

	public record Platform(ServiceStatus database, ServiceStatus mqttBroker, Telemetry telemetry) {
	}

	public record Telemetry(TelemetryStatus status, Instant lastReadingAt, long staleBicycles,
			long staleAfterSeconds) {
	}

	private final FleetStatistics fleet;
	private final TicketStatistics tickets;
	private final ObjectProvider<BrokerConnection> broker;
	private final Clock clock;
	private final Duration staleAfter;

	AdminDashboardService(FleetStatistics fleet, TicketStatistics tickets, ObjectProvider<BrokerConnection> broker,
			Clock clock, @Value("${mober.telemetry.stale-after:60s}") Duration staleAfter) {
		this.fleet = fleet;
		this.tickets = tickets;
		this.broker = broker;
		this.clock = clock;
		this.staleAfter = staleAfter;
	}

	public Dashboard snapshot() {
		Instant now = clock.instant();
		ServiceStatus mqttBroker = brokerStatus();
		try {
			StatusCounts fleetCounts = fleet.countByStatus();
			TelemetryFreshness freshness = fleet.telemetryFreshness(now.minus(staleAfter));
			TicketCounts ticketCounts = tickets.countByStatus();
			Telemetry telemetry = new Telemetry(
					TelemetryStatus.of(mqttBroker, freshness.staleBicycles(), fleetCounts.activeTotal()),
					freshness.lastReadingAt(), freshness.staleBicycles(), staleAfter.toSeconds());
			return new Dashboard(now, fleetCounts, new Platform(ServiceStatus.UP, mqttBroker, telemetry), ticketCounts);
		} catch (DataAccessException | TransactionException e) {
			// O painel serve precisamente para mostrar falhas: responde na mesma, com a base de dados em baixo
			LOG.warn("Base de dados indisponível no painel do administrador: {}", e.getMessage());
			return new Dashboard(now, null, new Platform(ServiceStatus.DOWN, mqttBroker, null), null);
		}
	}

	private ServiceStatus brokerStatus() {
		BrokerConnection connection = broker.getIfAvailable();
		if (connection == null) {
			return ServiceStatus.DESATIVADO;
		}
		return connection.isConnected() ? ServiceStatus.UP : ServiceStatus.DOWN;
	}
}
