package pt.ua.tqs.mober;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.test.jdbc.JdbcTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import pt.ua.tqs.mober.user.Role;
import pt.ua.tqs.mober.user.User;
import pt.ua.tqs.mober.user.UserRepository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * O que fica gravado em cada passo, da reserva ao ticket atribuído (US-EST-08). Os pedidos passam pela API real e as
 * verificações leem as tabelas do PostgreSQL.
 */
@SpringBootTest(properties = {"mober.pricing.price-per-km=0.11", "mober.pricing.late-fee-per-hour=3.25"})
@AutoConfigureMockMvc
@Import({TestDatabaseConfig.class, pt.ua.tqs.mober.fleet.PickupMqttTestConfig.class})
class RideFlowIT {

	@Autowired
	MockMvc mvc;

	@Autowired
	JdbcTemplate jdbc;

	@Autowired
	JwtEncoder encoder;

	@Autowired
	UserRepository users;

	private User admin;
	private User courier;
	private User operator;
	private Object bicycleId;
	private Object hubId;

	@BeforeEach
	void aChargedBicycleInAHub() throws Exception {
		clean();
		admin = users.save(new User("Admin", "flow-admin@example.org", "hash", Role.ADMIN));
		courier = users.save(new User("André", "flow-courier@example.org", "hash", Role.COURIER));
		operator = users.save(new User("Carlos", "flow-operator@example.org", "hash", Role.OPERATOR));
		send(admin, post("/api/hubs"), """
				{"identifier":"hub-flow","name":"Fluxo","latitude":40.6,"longitude":-8.6,"capacity":3}""", 201);
		send(admin, post("/api/bicycles"), """
				{"fleetId":"bike-101","hubIdentifier":"hub-flow"}""", 201);
		send(admin, patch("/api/bicycles/bike-101/battery"), "{\"batteryPercent\":90}", 200);
		bicycleId = row("select * from bicycle").get("id");
		hubId = row("select * from hub").get("id");
	}

	/** A base é partilhada com outros testes; a ordem respeita as referências entre as tabelas. */
	@AfterEach
	void clean() {
		JdbcTestUtils.deleteFromTables(jdbc, "maintenance_ticket", "fault_report", "pickup_command", "pickup_attempt",
				"payment", "telemetry_receipt", "usage_period", "usage", "reservation", "deposit_authorization",
				"bicycle", "hub", "users");
	}

	@Test
	void eachStepLeavesTheRightDataInEachTable() throws Exception {
		reserve();
		pickUp();
		reportAFault();
		assignTheTicket();
	}

	private void reserve() throws Exception {
		send(courier, post("/api/reservations"), "{\"bicycleFleetId\":\"bike-101\"}", 201);

		assertThat(row("select * from reservation"))
				.containsEntry("status", "ATIVA")
				.containsEntry("user_id", courier.getId())
				.containsEntry("bicycle_id", bicycleId)
				.containsEntry("hub_id", hubId);
		assertThat(holds("select expires_at - created_at = interval '30 minutes' from reservation")).isTrue();
		assertThat(row("select * from bicycle")).containsEntry("status", "RESERVADA");
	}

	private void pickUp() throws Exception {
		send(courier, post("/api/rides/pickups"),
				"{\"requestId\":\"%s\",\"bicycleFleetId\":\"bike-101\"}".formatted(java.util.UUID.randomUUID()), 200);

		assertThat(row("select * from reservation"))
				.containsEntry("status", "LEVANTADA")
				.containsEntry("active_user_id", null)
				.containsEntry("active_bicycle_id", null);
		Map<String, Object> usage = row("select * from usage");
		assertThat(usage)
				.containsEntry("user_id", courier.getId())
				.containsEntry("status", "ATIVA")
				.containsEntry("ended_at", null)
				.containsEntry("active_user_id", courier.getId())
				.containsEntry("price_per_km", new java.math.BigDecimal("0.110"))
				.containsEntry("late_fee_per_hour", new java.math.BigDecimal("3.25"));
		assertThat(row("select * from deposit_authorization")).containsEntry("status", "AUTHORIZED");
		assertThat(holds("select return_due_at - started_at = interval '10 hours' from usage")).isTrue();
		assertThat(row("select * from usage_period"))
				.containsEntry("usage_id", usage.get("id"))
				.containsEntry("bicycle_id", bicycleId)
				.containsEntry("reservation_id", row("select * from reservation").get("id"))
				.containsEntry("pickup_hub_id", hubId)
				.containsEntry("started_at", usage.get("started_at"))
				.containsEntry("ended_at", null)
				.containsEntry("active_bicycle_id", bicycleId)
				.containsEntry("active_usage_id", usage.get("id"));
		assertThat(row("select * from bicycle"))
				.containsEntry("status", "EM_USO")
				.containsEntry("current_hub_id", null);
	}

	private void reportAFault() throws Exception {
		send(courier, post("/api/fault-reports"), """
				{"description":"O travão não trava","latitude":40.6412,"longitude":-8.6501}""", 201);

		Map<String, Object> report = row("select * from fault_report");
		assertThat(report)
				.containsEntry("type", "AVARIA")
				.containsEntry("user_id", courier.getId())
				.containsEntry("bicycle_id", bicycleId)
				.containsEntry("description", "O travão não trava");
		assertThat((BigDecimal) report.get("latitude")).isEqualByComparingTo("40.6412");
		assertThat((BigDecimal) report.get("longitude")).isEqualByComparingTo("-8.6501");

		assertThat(row("select * from maintenance_ticket"))
				.containsEntry("fault_report_id", report.get("id"))
				.containsEntry("usage_period_id", row("select * from usage_period").get("id"))
				.containsEntry("bicycle_id", bicycleId)
				.containsEntry("type", "AVARIA")
				.containsEntry("origin", "REPORTE")
				.containsEntry("status", "ABERTO")
				.containsEntry("assignee_id", null)
				.containsEntry("description", "O travão não trava")
				.containsEntry("created_at", report.get("created_at"));
		assertThat(holds("select due_at - created_at = interval '24 hours' from maintenance_ticket")).isTrue();

		// a utilização e o período fecham no instante do reporte
		assertThat(row("select * from usage"))
				.containsEntry("status", "CONCLUIDA")
				.containsEntry("ended_at", report.get("created_at"))
				.containsEntry("active_user_id", null);
		assertThat(row("select * from usage_period"))
				.containsEntry("ended_at", report.get("created_at"))
				.containsEntry("active_bicycle_id", null)
				.containsEntry("active_usage_id", null);
		assertThat(row("select * from bicycle"))
				.containsEntry("status", "SUSPEITA_AVARIA")
				.containsEntry("fault_blocked", true);
	}

	private void assignTheTicket() throws Exception {
		Object ticketId = row("select * from maintenance_ticket").get("id");

		send(admin, patch("/api/tickets/" + ticketId + "/assignee"),
				"{\"operatorId\":%d}".formatted(operator.getId()), 200);

		assertThat(row("select * from maintenance_ticket"))
				.containsEntry("status", "EM_CURSO")
				.containsEntry("assignee_id", operator.getId());
		assertThat(row("select * from bicycle")).containsEntry("status", "SUSPEITA_AVARIA");
	}

	/** A única linha que a consulta devolve: falha se não houver nenhuma ou houver mais. */
	private Map<String, Object> row(String query) {
		return jdbc.queryForMap(query);
	}

	private Boolean holds(String query) {
		return jdbc.queryForObject(query, Boolean.class);
	}

	private void send(User user, MockHttpServletRequestBuilder request, String body, int expected) throws Exception {
		JwtClaimsSet claims = JwtClaimsSet.builder().subject(user.getId().toString())
				.expiresAt(Instant.now().plusSeconds(60)).build();
		JwsHeader header = JwsHeader.with(MacAlgorithm.HS256).build();
		request.header("Authorization",
				"Bearer " + encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue());
		if (body != null) {
			request.contentType(MediaType.APPLICATION_JSON).content(body);
		}
		mvc.perform(request).andExpect(status().is(expected));
	}
}
