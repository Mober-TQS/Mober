package pt.ua.tqs.mober.bdd;

import java.math.BigDecimal;
import java.time.Clock;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;

import io.cucumber.java.pt.Então;
import io.cucumber.java.pt.Quando;
import pt.ua.tqs.mober.fleet.TelemetryReading;
import pt.ua.tqs.mober.fleet.VehicleFault;
import pt.ua.tqs.mober.maintenance.TelemetryFaultService;

import static org.assertj.core.api.Assertions.assertThat;

/** Avarias que chegam na telemetria (SCRUM-300). A ligação ao broker é testada em {@code MqttTelemetryIT}. */
public class TelemetryFaultSteps {

	@Autowired
	TelemetryFaultService faults;

	@Autowired
	FleetScenarioContext context;

	@Autowired
	Clock clock;

	@Quando("a bicicleta {string} comunica a avaria {string}")
	public void theBicycleReportsAFault(String fleetId, String code) {
		faults.handle(VehicleFault.in(new TelemetryReading(fleetId, new BigDecimal("90"), clock.instant(),
				UUID.randomUUID(), null, null, null, null, null, code)));
	}

	@Quando("a bicicleta {string} confirma a ausência de avarias")
	public void healthyReading(String fleetId) {
		faults.handle(new VehicleFault(fleetId, null, false, clock.instant()));
	}

	@Então("há um só ticket aberto da bicicleta {string}, com origem na telemetria")
	public void thereIsATelemetryTicket(String fleetId) {
		assertThat(context.<Integer>read("$.length()")).isEqualTo(1);
		assertThat(context.<String>read("$[0].fleetId")).isEqualTo(fleetId);
		assertThat(context.<String>read("$[0].type")).isEqualTo("AVARIA");
		assertThat(context.<String>read("$[0].origin")).isEqualTo("TELEMETRIA");
		assertThat(context.<String>read("$[0].status")).isEqualTo("ABERTO");
	}
}
