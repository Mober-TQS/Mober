package pt.ua.tqs.mober.fleet;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;
import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Indicadores globais da frota para o painel do administrador (US-ADM-05), sem expor as entidades fora da frota.
 * Só lê: não altera bicicletas nem hubs.
 */
@Component
public class FleetStatistics {

	/**
	 * Contagens por estado (BR-DASH-01) e disponibilidade da frota ativa (BR-DASH-02).
	 *
	 * @param byStatus os 6 estados, pela ordem de {@link BicycleStatus}, incluindo os que estão a zero
	 * @param activeTotal todas as bicicletas exceto as {@code RETIRADA}
	 * @param availabilityRate {@code DISPONIVEL / activeTotal}, entre 0 e 1; {@code null} se a frota ativa está vazia
	 */
	@Schema(description = "Bicicletas por estado")
	public record StatusCounts(
			@Schema(description = "Número de bicicletas em cada estado, incluindo os que estão a zero") Map<BicycleStatus, Long> byStatus,
			@Schema(description = "Todas as bicicletas exceto as RETIRADA") long activeTotal,
			@Schema(description = "DISPONIVEL a dividir pelo total ativo, entre 0 e 1; vazio se a frota ativa está vazia") Double availabilityRate) {
	}

	/**
	 * Frescura da telemetria (BR-DASH-03 e BR-DASH-05).
	 *
	 * @param lastReadingAt leitura mais recente de qualquer bicicleta; {@code null} se nunca houve
	 * @param staleBicycles bicicletas ativas sem leituras desde o limite pedido
	 */
	public record TelemetryFreshness(Instant lastReadingAt, long staleBicycles) {
	}

	private final BicycleRepository bicycles;

	FleetStatistics(BicycleRepository bicycles) {
		this.bicycles = bicycles;
	}

	@Transactional(readOnly = true)
	public StatusCounts countByStatus() {
		Map<BicycleStatus, Long> byStatus = new EnumMap<>(BicycleStatus.class);
		for (BicycleStatus status : BicycleStatus.values()) {
			byStatus.put(status, 0L);
		}
		for (BicycleRepository.StatusCount count : bicycles.countGroupedByStatus()) {
			byStatus.put(count.getStatus(), count.getTotal());
		}
		long total = byStatus.values().stream().mapToLong(Long::longValue).sum();
		// As retiradas saíram da frota de vez: contá-las baixaria a disponibilidade a cada retirada (decisão D4)
		long activeTotal = total - byStatus.get(BicycleStatus.RETIRADA);
		Double availabilityRate = activeTotal == 0 ? null
				: (double) byStatus.get(BicycleStatus.DISPONIVEL) / activeTotal;
		return new StatusCounts(Collections.unmodifiableMap(byStatus), activeTotal, availabilityRate);
	}

	/** @param cutoff uma bicicleta cuja última leitura é anterior a este instante está sem sinal */
	@Transactional(readOnly = true)
	public TelemetryFreshness telemetryFreshness(Instant cutoff) {
		return new TelemetryFreshness(bicycles.findLatestReadingAt(), bicycles.countActiveWithoutReadingSince(cutoff));
	}
}
