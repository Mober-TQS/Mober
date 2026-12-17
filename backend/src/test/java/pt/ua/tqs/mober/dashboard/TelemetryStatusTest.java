package pt.ua.tqs.mober.dashboard;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;

/** Estado global da telemetria (BR-DASH-04), a partir do broker e das bicicletas ativas sem sinal. */
class TelemetryStatusTest {

	@ParameterizedTest(name = "broker {0}, {1} sem sinal em {2} ativas: {3}")
	@CsvSource({
			// broker ligado: depende das bicicletas sem sinal
			"UP,          0,  10, OK",
			"UP,          0,   0, OK",          // frota ativa vazia
			"UP,          1,  10, DEGRADADO",   // a primeira sem sinal já degrada
			"UP,         10,  10, FALHA",       // todas sem sinal
			// broker em baixo ou não configurado: falha, mesmo com todas as bicicletas com sinal
			"DOWN,        0,  10, FALHA",
			"DESATIVADO,  0,  10, FALHA",
	})
	void followsTheBrokerAndTheBicyclesWithoutSignal(ServiceStatus broker, long stale, long active, TelemetryStatus expected) {
		assertThat(TelemetryStatus.of(broker, stale, active)).isEqualTo(expected);
	}
}
