package pt.ua.tqs.mober.fleet;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class FleetStatisticsTest {

	@Mock
	BicycleRepository bicycles;

	private FleetStatistics statistics;

	@BeforeEach
	void setUp() {
		statistics = new FleetStatistics(bicycles);
	}

	@Test
	void noAvailableBicycleInAnActiveFleetGivesARateOfZero() {
		givenCounts(row(BicycleStatus.MANUTENCAO, 4));

		assertThat(statistics.countByStatus().availabilityRate()).isZero();
	}

	@Test
	void onlyRetiredBicyclesLeaveTheRateEmptyInsteadOfZero() {
		givenCounts(row(BicycleStatus.RETIRADA, 3));

		FleetStatistics.StatusCounts counts = statistics.countByStatus();

		assertThat(counts.activeTotal()).isZero();
		assertThat(counts.availabilityRate()).isNull();
	}

	// ---------------------------------------------------------------- Ajudas (não são testes)
	// Servem só para dizer ao repositório falso que linhas a consulta devolve, por exemplo:
	// givenCounts(row(BicycleStatus.RETIRADA, 3)) = "há 3 bicicletas retiradas e mais nenhuma".

	/** Uma linha do resultado da consulta agrupada. */
	private record Row(BicycleStatus status, long total) implements BicycleRepository.StatusCount {
		@Override
		public BicycleStatus getStatus() {
			return status;
		}

		@Override
		public long getTotal() {
			return total;
		}
	}

	private static Row row(BicycleStatus status, long total) {
		return new Row(status, total);
	}

	private void givenCounts(Row... rows) {
		when(bicycles.countGroupedByStatus()).thenReturn(List.of(rows));
	}
}
