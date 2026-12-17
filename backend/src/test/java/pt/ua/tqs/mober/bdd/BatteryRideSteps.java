package pt.ua.tqs.mober.bdd;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.MockMvc;

import io.cucumber.java.pt.Dado;
import io.cucumber.java.pt.Então;
import io.cucumber.java.pt.Quando;
import pt.ua.tqs.mober.fleet.FleetTelemetry;
import pt.ua.tqs.mober.fleet.TelemetryReading;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/** Verifica o estado observado pela API. O corte da assistência é testado no simulador. */
public class BatteryRideSteps {
    @Autowired MockMvc mvc;
    @Autowired FleetScenarioContext context;
    @Autowired FleetTelemetry telemetry;
    @Autowired Clock clock;

    private String email;
    private String fleetId;
    private Number rideId;
    private TelemetryReading lastReading;

    @Dado("que acompanho a viagem de {string} na bicicleta {string}")
    public void trackRide(String courier, String bike) throws Exception {
        email = courier;
        fleetId = bike;
        rideId = fetchRide();
        assertThat(rideId).isNotNull();
    }

    @Quando("a bicicleta em viagem comunica uma carga de {string} por cento")
    public void recordCharge(String charge) {
        // Precisão de milissegundos e instantes distintos mesmo em execuções rápidas.
        Instant timestamp = lastReading == null
                ? clock.instant().truncatedTo(ChronoUnit.MILLIS).plusMillis(1)
                : lastReading.timestamp().plusMillis(1);
        // O contexto regista uma troca antes da viagem. A telemetria confirma essa primeira versão.
        lastReading = new TelemetryReading(fleetId, new BigDecimal(charge), timestamp,
                java.util.UUID.randomUUID(), null, null, null, null, null, null, null, 1);
        assertThat(telemetry.record(lastReading)).isTrue();
    }

    @Então("a viagem mantém a bicicleta com o nível de alerta {string}")
    public void checkAlert(String expected) throws Exception {
        checkReading();
        assertThat(context.<String>read("$.batteryAlert")).isEqualTo(expected);
    }

    @Quando("a última leitura da bicicleta em viagem é retransmitida")
    public void replayReading() {
        assertThat(telemetry.record(lastReading)).isFalse();
    }

    @Então("a viagem conserva a carga e o instante da leitura aceite")
    public void checkReading() throws Exception {
        assertThat(fetchRide()).isEqualTo(rideId);
        assertThat(context.<String>read("$.batteryStatus")).isEqualTo("FRESH");
        assertThat(Instant.parse(context.read("$.batteryUpdatedAt"))).isEqualTo(lastReading.timestamp());
        Number charge = context.read("$.batteryPercent");
        assertThat(new BigDecimal(charge.toString())).isEqualByComparingTo(
                lastReading.batteryPercent().setScale(2, java.math.RoundingMode.DOWN));
    }

    private Number fetchRide() throws Exception {
        context.rememberResponse(mvc.perform(get("/api/rides/me/active")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + context.tokenOf(email)))
                .andReturn().getResponse());
        assertThat(context.lastStatus()).isEqualTo(200);
        assertThat(context.<String>read("$.bicycleFleetId")).isEqualTo(fleetId);
        return context.read("$.id");
    }
}
