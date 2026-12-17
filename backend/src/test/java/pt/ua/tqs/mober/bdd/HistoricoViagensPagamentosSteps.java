package pt.ua.tqs.mober.bdd;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;

import io.cucumber.java.pt.Então;
import io.cucumber.java.pt.Quando;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/** Passos Gherkin para consulta do histórico de viagens concluídas e pagamentos (SCRUM-359). */
public class HistoricoViagensPagamentosSteps {

	@Autowired
	MockMvc mvc;

	@Autowired
	FleetScenarioContext context;

	@Quando("{string} consulta o seu histórico de viagens concluídas")
	public void courierQueriesCompletedRides(String email) throws Exception {
		sendGet(email, "/api/rides/me");
	}

	@Quando("{string} consulta o seu histórico de pagamentos")
	public void courierQueriesPayments(String email) throws Exception {
		sendGet(email, "/api/payments/me");
	}

	@Então("a consulta do histórico responde com o código {int}")
	public void historyRespondsWith(int status) {
		assertThat(context.lastStatus()).isEqualTo(status);
	}

	@Então("a resposta do histórico é uma lista vazia")
	public void historyResponseIsEmptyList() {
		List<Object> items = context.read("$");
		assertThat(items).isEmpty();
	}

	@Então("^o histórico de viagens contém (\\d+) viagem concluída da bicicleta \"([^\"]+)\" com custo total de (\\d+,\\d{2}) € e caução \"([^\"]+)\"$")
	public void rideHistoryContainsRide(int count, String fleetId, String totalCost, String depositStatus) {
		List<Map<String, Object>> rides = context.read("$");
		assertThat(rides).hasSize(count);
		BigDecimal expectedCost = parseEuro(totalCost);
		assertThat(rides).anySatisfy(ride -> {
			assertThat(ride.get("bicycleFleetId")).isEqualTo(fleetId);
			assertThat(new BigDecimal(ride.get("totalCost").toString())).isEqualByComparingTo(expectedCost);
			assertThat(ride.get("depositStatus")).isEqualTo(depositStatus);
		});
	}

	@Então("^o histórico de pagamentos inclui um movimento \"([^\"]+)\" de (\\d+,\\d{2}) € e um movimento \"([^\"]+)\" de (\\d+,\\d{2}) €$")
	public void paymentHistoryIncludesMovements(String firstType, String firstAmount,
			String secondType, String secondAmount) {
		List<Map<String, Object>> payments = context.read("$");
		assertPaymentPresent(payments, firstType, parseEuro(firstAmount));
		assertPaymentPresent(payments, secondType, parseEuro(secondAmount));
	}

	private void assertPaymentPresent(List<Map<String, Object>> payments, String type, BigDecimal amount) {
		assertThat(payments).anySatisfy(payment -> {
			assertThat(payment.get("type")).isEqualTo(type);
			assertThat(payment.get("status")).isEqualTo("SUCCEEDED");
			assertThat(new BigDecimal(payment.get("amount").toString())).isEqualByComparingTo(amount);
		});
	}

	private void sendGet(String email, String path) throws Exception {
		MockHttpServletResponse response = mvc.perform(get(path)
						.header(HttpHeaders.AUTHORIZATION, "Bearer " + context.tokenOf(email)))
				.andReturn()
				.getResponse();
		context.rememberResponse(response);
	}

	private static BigDecimal parseEuro(String value) {
		return new BigDecimal(value.replace(',', '.'));
	}
}
