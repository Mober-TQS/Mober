package pt.ua.tqs.mober.maintenance;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Indicadores globais dos tickets para o painel do administrador (US-ADM-05), sem expor as entidades. */
@Component
public class TicketStatistics {

	/**
	 * Contagens por estado e taxa de resolução (BR-DASH-06, decisão D2).
	 *
	 * @param byStatus os 3 estados, pela ordem de {@link TicketStatus}, incluindo os que estão a zero
	 * @param total todos os tickets, desde sempre
	 * @param resolutionRate {@code CONCLUIDO / total}, entre 0 e 1; {@code null} se não há tickets
	 */
	@Schema(description = "Tickets por estado")
	public record TicketCounts(
			@Schema(description = "Número de tickets em cada estado") Map<TicketStatus, Long> byStatus,
			@Schema(description = "Todos os tickets, desde sempre") long total,
			@Schema(description = "CONCLUIDO a dividir pelo total, entre 0 e 1; vazio se não há tickets") Double resolutionRate) {
	}

	private final TicketRepository tickets;

	TicketStatistics(TicketRepository tickets) {
		this.tickets = tickets;
	}

	@Transactional(readOnly = true)
	public TicketCounts countByStatus() {
		Map<TicketStatus, Long> byStatus = new EnumMap<>(TicketStatus.class);
		for (TicketStatus status : TicketStatus.values()) {
			byStatus.put(status, 0L);
		}
		for (TicketRepository.StatusCount count : tickets.countGroupedByStatus()) {
			byStatus.put(count.getStatus(), count.getTotal());
		}
		long total = byStatus.values().stream().mapToLong(Long::longValue).sum();
		Double resolutionRate = total == 0 ? null : (double) byStatus.get(TicketStatus.CONCLUIDO) / total;
		return new TicketCounts(Collections.unmodifiableMap(byStatus), total, resolutionRate);
	}
}
