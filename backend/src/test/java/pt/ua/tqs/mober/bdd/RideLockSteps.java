package pt.ua.tqs.mober.bdd;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import io.cucumber.java.pt.Então;
import io.cucumber.java.pt.Quando;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** Passos BDD do bloqueio temporário em paragens curtas (US-EST-04). */
public class RideLockSteps {

	@Autowired
	MockMvc mvc;

	@Autowired
	FleetScenarioContext context;

	@Quando("{string} bloqueia temporariamente a bicicleta em viagem")
	public void locksActiveRide(String email) throws Exception {
		send(email, post("/api/rides/me/lock"));
	}

	@Quando("{string} desbloqueia a bicicleta em viagem")
	public void unlocksActiveRide(String email) throws Exception {
		send(email, post("/api/rides/me/unlock"));
	}

	@Então("a operação de bloqueio responde com o código {int}")
	public void lockOperationRespondsWith(int status) {
		assertThat(context.lastStatus()).isEqualTo(status);
		assertThat(context.<String>read("$.bicycleStatus")).isEqualTo("EM_USO");
	}

	@Então("a operação de bloqueio falha com o código {int} e erro {string}")
	public void lockOperationFailsWith(int status, String code) {
		assertThat(context.lastStatus()).isEqualTo(status);
		assertThat(context.<String>readEvenOnError("$.code")).isEqualTo(code);
	}

	@Então("o desbloqueio é recusado por bateria crítica")
	public void unlockRefusedByCriticalBattery() {
		assertThat(context.lastStatus()).isEqualTo(409);
		assertThat(context.<String>readEvenOnError("$.code")).isEqualTo("CRITICAL_BATTERY");
	}

	@Então("a viagem ativa de {string} mantém a bicicleta {string} em uso com o cadeado {string}")
	public void activeRideKeepsBicycleInUseWithLockState(String email, String fleetId, String lockState)
			throws Exception {
		send(email, get("/api/rides/me/active"));
		assertThat(context.lastStatus()).isEqualTo(200);
		assertThat(context.<String>read("$.bicycleFleetId")).isEqualTo(fleetId);
		assertThat(context.<String>read("$.lockState")).isEqualTo(lockState);
	}

	private void send(String email, MockHttpServletRequestBuilder request) throws Exception {
		request.header(HttpHeaders.AUTHORIZATION, "Bearer " + context.tokenOf(email));
		context.rememberResponse(mvc.perform(request).andReturn().getResponse());
	}
}
