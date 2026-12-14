package pt.ua.tqs.mober.fleet;

import java.util.regex.Pattern;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import pt.ua.tqs.mober.support.web.Accessibility;
import pt.ua.tqs.mober.support.web.MapPage;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;

class ReservationWebIT extends CourierMapSupport {
	private Hub station;
	private String chosen;
	private String alternative;
	private MapPage map;

	@BeforeEach
	void prepareStation() {
		station = hub("Central", 40.64);
		chosen = bike(station, 75);
		alternative = bike(station, 90);
		map = openMap();
		map.selectHub(station.getName());
	}

	@Test
	void reservationShowsBikeStationAndPickupDeadline() {
		map.reserveButton(chosen).click();

		assertThat(map.reservation()).containsText("Reserva confirmada.");
		assertThat(map.reservation()).containsText("Bicicleta " + chosen + " · " + station.getName());
		Accessibility.check(page);
		assertThat(map.reservation()).containsText(Pattern.compile("Levanta até .*\\d{2}:\\d{2}"));
	}

	@Test
	void activeReservationSurvivesReload() {
		map.reserveButton(chosen).click();
		assertThat(map.reservation()).containsText("Reserva confirmada.");
		String deadline = map.reservation().getByText(Pattern.compile("^Levanta até")).innerText();

		page.reload();

		assertThat(map.reservation()).containsText("Bicicleta " + chosen + " · " + station.getName());
		assertThat(map.reservation()).containsText(deadline);
		assertThat(map.reservation().getByText("Levantar bicicleta reservada")).isEnabled();
	}

	@Test
	void activeReservationDisablesOtherAvailableBikes() {
		assertThat(map.reserveButton(alternative)).isEnabled();
		map.reserveButton(chosen).click();
		assertThat(map.reservation()).containsText("Reserva confirmada.");

		map.selectHub(station.getName());
		assertThat(map.reserveButton(chosen)).hasCount(0);
		assertThat(map.reserveButton(alternative)).isDisabled();
		assertThat(map.reservation()).containsText(chosen);
	}

	@Test
	void anotherCourierCanOnlyReserveTheRemainingBikeAfterReload() {
		MapPage other = openMap(newSession());
		other.selectHub(station.getName());
		assertThat(other.reserveButton(chosen)).isEnabled();

		map.reserveButton(chosen).click();
		assertThat(map.reservation()).containsText("Reserva confirmada.");
		other.page().reload();
		other.selectHub(station.getName());

		assertThat(other.reserveButton(alternative)).isEnabled();
		assertThat(other.reserveButton(chosen)).hasCount(0);
		other.reserveButton(alternative).click();
		assertThat(other.reservation()).containsText("Reserva confirmada.");
		assertThat(other.reservation()).containsText(alternative);
		assertThat(map.reservation()).containsText(chosen);
	}
}
