package pt.ua.tqs.mober.dashboard;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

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

	/** Resposta do painel. */
	@Schema(description = "Indicadores do painel do administrador")
	public record Dashboard(
			@Schema(description = "Quando os indicadores foram calculados") Instant generatedAt,
			@Schema(description = "Bicicletas por estado e taxa de disponibilidade") StatusCounts fleet,
			@Schema(description = "Estado do broker MQTT e da telemetria") Platform platform,
			@Schema(description = "Tickets por estado e taxa de resolução") TicketCounts tickets) {
	}

	@Schema(description = "Estado da plataforma")
	public record Platform(
			@Schema(description = "Ligação ao broker MQTT") ServiceStatus mqttBroker,
			@Schema(description = "Frescura da telemetria") Telemetry telemetry) {
	}

	@Schema(description = "Frescura da telemetria da frota")
	public record Telemetry(
			@Schema(description = "Situação da telemetria") TelemetryStatus status,
			@Schema(description = "Leitura mais recente de qualquer bicicleta; vazio se nunca houve") Instant lastReadingAt,
			@Schema(description = "Bicicletas ativas sem leituras recentes") long staleBicycles,
			@Schema(description = "Segundos sem leituras a partir dos quais uma bicicleta conta como desatualizada") long staleAfterSeconds) {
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
		StatusCounts fleetCounts = fleet.countByStatus();
		TelemetryFreshness freshness = fleet.telemetryFreshness(now.minus(staleAfter));
		TicketCounts ticketCounts = tickets.countByStatus();
		Telemetry telemetry = new Telemetry(
				TelemetryStatus.of(mqttBroker, freshness.staleBicycles(), fleetCounts.activeTotal()),
				freshness.lastReadingAt(), freshness.staleBicycles(), staleAfter.toSeconds());
		return new Dashboard(now, fleetCounts, new Platform(mqttBroker, telemetry), ticketCounts);
	}

	private ServiceStatus brokerStatus() {
		BrokerConnection connection = broker.getIfAvailable();
		if (connection == null) {
			return ServiceStatus.DESATIVADO;
		}
		return connection.isConnected() ? ServiceStatus.UP : ServiceStatus.DOWN;
	}
}
