package pt.ua.tqs.mober.maintenance;

import java.time.Duration;
import java.time.Instant;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import pt.ua.tqs.mober.user.Role;
import pt.ua.tqs.mober.user.User;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Estado do SLA (BR-MAN-05) e atribuição (BR-MAN-06) na própria entidade. */
class TicketTest {

	private static final Instant CREATED = Instant.parse("2026-12-07T10:00:00Z");
	private static final Duration SLA = Duration.ofHours(24);
	private static final Duration RISK = Duration.ofHours(4);

	private final Ticket ticket = new Ticket(null, TicketType.AVARIA, TicketOrigin.MANUAL, "Travões", CREATED, SLA);

	@Test
	void startsOpenAndIsDueTwentyFourHoursLater() {
		assertThat(ticket.getStatus()).isEqualTo(TicketStatus.ABERTO);
		assertThat(ticket.getAssignee()).isNull();
		assertThat(ticket.getDueAt()).isEqualTo(Instant.parse("2026-12-08T10:00:00Z"));
	}

	@ParameterizedTest
	@CsvSource({
			"2026-12-07T10:00:00Z, DENTRO_DO_PRAZO",
			"2026-12-08T05:59:59Z, DENTRO_DO_PRAZO",
			"2026-12-08T06:00:00Z, EM_RISCO",
			"2026-12-08T10:00:00Z, EM_RISCO",
			"2026-12-08T10:00:01Z, ATRASADO" })
	void slaOfAnUnfinishedTicketDependsOnTheTimeLeft(Instant now, SlaState expected) {
		assertThat(ticket.slaState(now, RISK)).isEqualTo(expected);

		ticket.assignTo(operator());

		assertThat(ticket.slaState(now, RISK)).as("em curso").isEqualTo(expected);
	}

	@ParameterizedTest
	@CsvSource({ "2026-12-08T10:00:00Z, CUMPRIDO", "2026-12-08T10:00:01Z, INCUMPRIDO" })
	void slaOfAFinishedTicketDependsOnWhenItWasClosed(Instant closed, SlaState expected) {
		ticket.close(closed);

		assertThat(ticket.slaState(CREATED.plus(Duration.ofDays(30)), RISK)).isEqualTo(expected);
	}

	@Test
	void aClosedTicketCannotBeAssigned() {
		ticket.close(CREATED);
		User operator = operator();

		assertThatThrownBy(() -> ticket.assignTo(operator)).isInstanceOf(IllegalStateException.class);
	}

	private static User operator() {
		return new User("Carlos", "carlos@mober.test", "hash", Role.OPERATOR);
	}
}
