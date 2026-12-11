package pt.ua.tqs.mober.maintenance;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Prazos dos tickets ({@code mober.tickets.*}, BR-MAN-05).
 *
 * @param sla        tempo para resolver um ticket, contado desde a criação
 * @param riskWindow tempo antes do prazo em que o ticket passa a estar em risco
 */
@ConfigurationProperties("mober.tickets")
public record TicketProperties(@DefaultValue("24h") Duration sla, @DefaultValue("4h") Duration riskWindow) {

	public TicketProperties {
		if (!sla.isPositive()) {
			throw new IllegalArgumentException("mober.tickets.sla tem de ser positivo");
		}
		if (riskWindow.isNegative() || riskWindow.compareTo(sla) >= 0) {
			throw new IllegalArgumentException("mober.tickets.risk-window tem de ficar entre 0 e o SLA");
		}
	}
}
