package pt.ua.tqs.mober.maintenance;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TicketStatisticsTest {

	@Mock
	TicketRepository tickets;

	private TicketStatistics statistics;

	@BeforeEach
	void setUp() {
		statistics = new TicketStatistics(tickets);
	}

	@Test
	void ticketsWithNoneClosedGiveARateOfZero() {
		givenCounts(row(TicketStatus.ABERTO, 4));

		assertThat(statistics.countByStatus().resolutionRate()).isZero();
	}

	@Test
	void withoutTicketsTheRateIsEmptyInsteadOfZero() {
		givenCounts();

		TicketStatistics.TicketCounts counts = statistics.countByStatus();

		assertThat(counts.total()).isZero();
		assertThat(counts.resolutionRate()).isNull();
	}

	// ---------------------------------------------------------------- Ajudas (não são testes)
	// Servem só para dizer ao repositório falso que linhas a consulta devolve, por exemplo:
	// givenCounts(row(TicketStatus.ABERTO, 4)) = "há 4 tickets abertos e mais nenhum".

	/** Uma linha do resultado da consulta agrupada. */
	private record Row(TicketStatus status, long total) implements TicketRepository.StatusCount {
		@Override
		public TicketStatus getStatus() {
			return status;
		}

		@Override
		public long getTotal() {
			return total;
		}
	}

	private static Row row(TicketStatus status, long total) {
		return new Row(status, total);
	}

	private void givenCounts(Row... rows) {
		when(tickets.countGroupedByStatus()).thenReturn(List.of(rows));
	}
}
