package pt.ua.tqs.mober.fleet;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import pt.ua.tqs.mober.fleet.FleetService.BicycleView;
import pt.ua.tqs.mober.fleet.FleetService.HubView;
import pt.ua.tqs.mober.user.Role;
import pt.ua.tqs.mober.user.SecurityConfig;
import pt.ua.tqs.mober.user.User;
import pt.ua.tqs.mober.user.UserRepository;

import static org.junit.jupiter.params.provider.Arguments.arguments;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Contrato HTTP da frota (camada web apenas): rotas, validação do corpo, códigos de estado, tradução das regras
 * para respostas e permissões por role (BR-INV-09). O {@link FleetService} é substituído por um mock: as regras de
 * negócio estão em {@code FleetServiceTest}. As regras de segurança são as reais ({@link SecurityConfig}) e os
 * tokens são assinados pelo mesmo codificador da aplicação; só a leitura da conta é simulada.
 */
@WebMvcTest({ HubController.class, BicycleController.class })
@Import(SecurityConfig.class)
class FleetControllersTest {

	private static final long ADMIN = 1;
	private static final long OPERATOR = 2;
	private static final long COURIER = 3;

	private static final BigDecimal LAT = new BigDecimal("40.6412");
	private static final BigDecimal LON = new BigDecimal("-8.6501");
	private static final String ID_64 = "a".repeat(64);

	@Autowired
	MockMvc mvc;

	@Autowired
	JwtEncoder jwtEncoder;

	@MockitoBean
	FleetService service;

	@MockitoBean
	UserRepository users;

	@BeforeEach
	void givenAccounts() {
		account(ADMIN, Role.ADMIN);
		account(OPERATOR, Role.OPERATOR);
		account(COURIER, Role.COURIER);
	}

	// ---- hubs (BR-INV-01) ----

	@Test
	void creatingAHubAnswers201WithTheHub() throws Exception {
		when(service.createHub("hub-forum", "Forum Aveiro", LAT, LON, 3))
				.thenReturn(new HubView("hub-forum", "Forum Aveiro", LAT, LON, 3, true, 0, 3, 0));

		mvc.perform(as(ADMIN, post("/api/hubs"), hub("hub-forum", "Forum Aveiro", "40.6412", "-8.6501", "3")))
				.andExpect(status().isCreated())
				.andExpect(header().doesNotExist(HttpHeaders.LOCATION))
				.andExpect(jsonPath("$.identifier").value("hub-forum"))
				.andExpect(jsonPath("$.freeSlots").value(3));
	}

	/** Os valores-limite aceites chegam ao serviço tal como foram enviados. */
	@Test
	void theBoundaryValuesOfAHubAreAccepted() throws Exception {
		when(service.createHub(ID_64, "Limite", new BigDecimal("90"), new BigDecimal("-180"), 1))
				.thenReturn(new HubView(ID_64, "Limite", BigDecimal.ONE, BigDecimal.ONE, 1, true, 0, 1, 0));

		mvc.perform(as(ADMIN, post("/api/hubs"), hub(ID_64, "Limite", "90", "-180", "1")))
				.andExpect(status().isCreated());
	}

	static Stream<Arguments> invalidHubs() {
		return Stream.of(
				arguments("capacidade 0", hub("hub-a", "Hub A", "40.6", "-8.6", "0")),
				arguments("latitude 90.0001", hub("hub-a", "Hub A", "90.0001", "-8.6", "3")),
				arguments("longitude -180.0001", hub("hub-a", "Hub A", "40.6", "-180.0001", "3")),
				arguments("identificador com /", hub("hub/a", "Hub A", "40.6", "-8.6", "3")),
				arguments("identificador com 65 caracteres", hub("a".repeat(65), "Hub A", "40.6", "-8.6", "3")),
				arguments("nome em branco", hub("hub-a", " ", "40.6", "-8.6", "3")),
				arguments("nome com 101 caracteres", hub("hub-a", "n".repeat(101), "40.6", "-8.6", "3")),
				arguments("sem capacidade", """
						{"identifier":"hub-a","name":"Hub A","latitude":40.6,"longitude":-8.6}"""));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("invalidHubs")
	void anInvalidHubIsAnswered400WithoutReachingTheService(String reason, String body) throws Exception {
		mvc.perform(as(ADMIN, post("/api/hubs"), body)).andExpect(status().isBadRequest());

		verifyNoInteractions(service);
	}

	@Test
	void listingHubsShowsTheirOccupancyAndEligibleBicycles() throws Exception {
		when(service.listHubs()).thenReturn(List.of(new HubView("hub-forum", "Forum Aveiro", LAT, LON, 3, true, 2, 1, 1)));

		mvc.perform(as(OPERATOR, get("/api/hubs"), null))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$[0].identifier").value("hub-forum"))
				.andExpect(jsonPath("$[0].occupied").value(2))
				.andExpect(jsonPath("$[0].freeSlots").value(1))
				.andExpect(jsonPath("$[0].eligibleBicycles").value(1));
	}

	@Test
	void listingBicyclesShowsTheirStatusAndEligibility() throws Exception {
		when(service.listBicycles(null, null)).thenReturn(List.of(new BicycleView("mober-bike-0001", "hub-forum",
				BicycleStatus.DISPONIVEL, new BigDecimal("80"), true)));

		mvc.perform(as(OPERATOR, get("/api/bicycles"), null))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$[0].fleetId").value("mober-bike-0001"))
				.andExpect(jsonPath("$[0].status").value("DISPONIVEL"))
				.andExpect(jsonPath("$[0].batteryPercent").value(80))
				.andExpect(jsonPath("$[0].eligibleForBooking").value(true));
	}

	@Test
	void registeringABicycleInAnUnknownHubIsAnswered404() throws Exception {
		when(service.registerBicycle("mober-bike-0001", "hub-x")).thenThrow(new FleetException.NotFound("Hub não encontrado"));

		mvc.perform(as(ADMIN, post("/api/bicycles"), """
				{"fleetId":"mober-bike-0001","hubIdentifier":"hub-x"}"""))
				.andExpect(status().isNotFound())
				.andExpect(jsonPath("$.detail").value("Hub não encontrado"));
	}

	// ---- bicicletas (BR-INV-02 a BR-INV-07, BR-INV-10) ----

	@Test
	void registeringABicycleAnswers201WithTheBicycle() throws Exception {
		when(service.registerBicycle("mober-bike-0001", "hub-forum"))
				.thenReturn(new BicycleView("mober-bike-0001", "hub-forum", BicycleStatus.DISPONIVEL, null, false));

		mvc.perform(as(ADMIN, post("/api/bicycles"), """
				{"fleetId":"mober-bike-0001","hubIdentifier":"hub-forum"}"""))
				.andExpect(status().isCreated())
				.andExpect(header().doesNotExist(HttpHeaders.LOCATION))
				.andExpect(jsonPath("$.status").value("DISPONIVEL"))
				.andExpect(jsonPath("$.batteryPercent").isEmpty());
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = {
			"{\"fleetId\":\"mober/bike-0001\",\"hubIdentifier\":\"hub-forum\"}",
			"{\"fleetId\":\"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa\",\"hubIdentifier\":\"hub-forum\"}",
			"{\"fleetId\":\"mober-bike-0001\"}",
			"{\"hubIdentifier\":\"hub-forum\"}" })
	void anInvalidBicycleIsAnswered400WithoutReachingTheService(String body) throws Exception {
		mvc.perform(as(ADMIN, post("/api/bicycles"), body)).andExpect(status().isBadRequest());

		verifyNoInteractions(service);
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{}", "{\"status\":\"VOADORA\"}" })
	void aStatusChangeWithoutAKnownStatusIsAnswered400(String body) throws Exception {
		mvc.perform(as(ADMIN, patch("/api/bicycles/mober-bike-0001/status"), body))
				.andExpect(status().isBadRequest());

		verifyNoInteractions(service);
	}

	@Test
	void theStatusChangeReachesTheServiceWithTheDestinationHub() throws Exception {
		when(service.changeStatus("mober-bike-0001", BicycleStatus.DISPONIVEL, "hub-forum"))
				.thenReturn(new BicycleView("mober-bike-0001", "hub-forum", BicycleStatus.DISPONIVEL, null, false));

		mvc.perform(as(ADMIN, patch("/api/bicycles/mober-bike-0001/status"), """
				{"status":"DISPONIVEL","hubIdentifier":"hub-forum"}"""))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.hubIdentifier").value("hub-forum"));
	}

	@Test
	void theListFiltersArePassedToTheService() throws Exception {
		when(service.listBicycles(BicycleStatus.MANUTENCAO, "hub-forum"))
				.thenReturn(List.of(new BicycleView("mober-bike-0002", null, BicycleStatus.MANUTENCAO, null, false)));

		mvc.perform(as(ADMIN, get("/api/bicycles?status=MANUTENCAO&hub=hub-forum"), null))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$[0].fleetId").value("mober-bike-0002"));
	}

	// ---- rebalanceamento (BR-INV-11 a BR-INV-13) ----

	@Test
	void movingABicycleReachesTheServiceWithBothHubs() throws Exception {
		when(service.moveBicycle("mober-bike-0001", "hub-forum", "hub-estacao"))
				.thenReturn(new BicycleView("mober-bike-0001", "hub-estacao", BicycleStatus.DISPONIVEL, null, false));

		mvc.perform(as(OPERATOR, patch("/api/bicycles/mober-bike-0001/hub"), """
				{"fromHubIdentifier":"hub-forum","toHubIdentifier":"hub-estacao"}"""))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.hubIdentifier").value("hub-estacao"));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = {
			"{\"toHubIdentifier\":\"hub-estacao\"}",
			"{\"fromHubIdentifier\":\"hub-forum\"}",
			"{\"fromHubIdentifier\":\" \",\"toHubIdentifier\":\"hub-estacao\"}",
			"{\"fromHubIdentifier\":\"hub/forum\",\"toHubIdentifier\":\"hub-estacao\"}",
			"{\"fromHubIdentifier\":\"hub-forum\",\"toHubIdentifier\":\"hub/estacao\"}" })
	void anInvalidMoveIsAnswered400WithoutReachingTheService(String body) throws Exception {
		mvc.perform(as(OPERATOR, patch("/api/bicycles/mober-bike-0001/hub"), body))
				.andExpect(status().isBadRequest());

		verifyNoInteractions(service);
	}

	/** Os valores-limite aceites (0 e 100) chegam ao serviço tal como foram enviados. */
	@ParameterizedTest(name = "bateria {0} %")
	@ValueSource(ints = { 0, 100 })
	void theBoundaryBatteryValuesAreAccepted(int percent) throws Exception {
		when(service.recordBattery("mober-bike-0001", percent))
				.thenReturn(new BicycleView("mober-bike-0001", "hub-forum", BicycleStatus.DISPONIVEL,
						new BigDecimal(percent), percent >= 75));

		mvc.perform(as(OPERATOR, patch("/api/bicycles/mober-bike-0001/battery"),
				"{\"batteryPercent\":" + percent + "}"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.batteryPercent").value(percent))
				.andExpect(jsonPath("$.eligibleForBooking").value(percent >= 75));
	}

	/**
	 * O 80,5 não pode ser truncado em silêncio para 80: o Jackson aceita um decimal num inteiro por omissão
	 * em algumas configurações, e o operador ficaria a ver gravado um valor que não escreveu.
	 */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{\"batteryPercent\":-1}", "{\"batteryPercent\":101}", "{\"batteryPercent\":80.5}",
			"{}", "{\"batteryPercent\":null}", "{\"batteryPercent\":\"abc\"}" })
	void anInvalidBatteryIsAnswered400WithoutReachingTheService(String body) throws Exception {
		mvc.perform(as(OPERATOR, patch("/api/bicycles/mober-bike-0001/battery"), body))
				.andExpect(status().isBadRequest());

		verifyNoInteractions(service);
	}

	@ParameterizedTest(name = "conta {0}")
	@ValueSource(longs = { ADMIN, OPERATOR })
	void theAdministratorAndTheOperatorRebalanceTheFleet(long account) throws Exception {
		when(service.moveBicycle("mober-bike-0001", "hub-forum", "hub-estacao"))
				.thenReturn(new BicycleView("mober-bike-0001", "hub-estacao", BicycleStatus.DISPONIVEL, null, false));
		when(service.recordBattery("mober-bike-0001", 80))
				.thenReturn(new BicycleView("mober-bike-0001", "hub-forum", BicycleStatus.DISPONIVEL,
						new BigDecimal(80), true));

		mvc.perform(as(account, patch("/api/bicycles/mober-bike-0001/hub"), """
				{"fromHubIdentifier":"hub-forum","toHubIdentifier":"hub-estacao"}"""))
				.andExpect(status().isOk());
		mvc.perform(as(account, patch("/api/bicycles/mober-bike-0001/battery"), "{\"batteryPercent\":80}"))
				.andExpect(status().isOk());
	}

	@Test
	void theCourierAndAnonymousUsersDoNotRebalanceTheFleet() throws Exception {
		String move = "{\"fromHubIdentifier\":\"hub-forum\",\"toHubIdentifier\":\"hub-estacao\"}";
		String battery = "{\"batteryPercent\":80}";

		mvc.perform(as(COURIER, patch("/api/bicycles/mober-bike-0001/hub"), move)).andExpect(status().isForbidden());
		mvc.perform(as(COURIER, patch("/api/bicycles/mober-bike-0001/battery"), battery))
				.andExpect(status().isForbidden());
		mvc.perform(patch("/api/bicycles/mober-bike-0001/hub").contentType(MediaType.APPLICATION_JSON).content(move))
				.andExpect(status().isUnauthorized());

		verifyNoInteractions(service);
	}

	static Stream<Arguments> rulesAndStatuses() {
		return Stream.of(
				arguments(new FleetException.NotFound("Bicicleta não encontrada"), HttpStatus.NOT_FOUND),
				arguments(new FleetException.InvalidRequest("É obrigatório indicar o hub de destino"),
						HttpStatus.BAD_REQUEST),
				arguments(new FleetException.HubFull("O hub não tem vagas livres"), HttpStatus.CONFLICT),
				arguments(new FleetException.HubInactive("O hub está inativo"), HttpStatus.CONFLICT),
				arguments(new FleetException.FaultBlocked("Impedimento por avaria"), HttpStatus.CONFLICT),
				arguments(new FleetException.InvalidTransition("Transição não permitida"), HttpStatus.CONFLICT),
				arguments(new FleetException.TransitionOfAnotherFlow("Recolha do operador"), HttpStatus.CONFLICT),
				arguments(new FleetException.NotAvailable("A bicicleta não está disponível"), HttpStatus.CONFLICT),
				arguments(new FleetException.LocationMismatch("A bicicleta não está no hub indicado"),
						HttpStatus.CONFLICT),
				arguments(new FleetException.Duplicate("Duplicada"), HttpStatus.CONFLICT));
	}

	/** Cada regra violada no serviço chega ao cliente com o seu código e o motivo no {@code detail}. */
	@ParameterizedTest(name = "{0} -> {1}")
	@MethodSource("rulesAndStatuses")
	void aViolatedRuleIsAnsweredWithItsStatusAndReason(FleetException rule, HttpStatus expected) throws Exception {
		when(service.changeStatus("mober-bike-0001", BicycleStatus.DISPONIVEL, "hub-forum")).thenThrow(rule);

		mvc.perform(as(ADMIN, patch("/api/bicycles/mober-bike-0001/status"), """
				{"status":"DISPONIVEL","hubIdentifier":"hub-forum"}"""))
				.andExpect(status().is(expected.value()))
				.andExpect(header().string(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_PROBLEM_JSON_VALUE))
				.andExpect(jsonPath("$.detail").value(rule.getMessage()));
	}

	// ---- permissões (BR-INV-09) ----

	@Test
	void withoutATokenTheFleetIsAnswered401() throws Exception {
		mvc.perform(get("/api/hubs")).andExpect(status().isUnauthorized());

		verifyNoInteractions(service);
	}

	@Test
	void theOperatorReadsTheFleet() throws Exception {
		mvc.perform(as(OPERATOR, get("/api/hubs"), null)).andExpect(status().isOk());
		mvc.perform(as(OPERATOR, get("/api/bicycles"), null)).andExpect(status().isOk());
	}

	@Test
	void theCourierDoesNotReadTheFleet() throws Exception {
		mvc.perform(as(COURIER, get("/api/hubs"), null)).andExpect(status().isForbidden());
		mvc.perform(as(COURIER, get("/api/bicycles"), null)).andExpect(status().isForbidden());

		verifyNoInteractions(service);
	}

	@ParameterizedTest(name = "conta {0}")
	@ValueSource(longs = { OPERATOR, COURIER })
	void onlyTheAdministratorChangesTheFleet(long account) throws Exception {
		mvc.perform(as(account, post("/api/hubs"), hub("hub-novo", "Novo", "40.6", "-8.6", "3")))
				.andExpect(status().isForbidden());
		mvc.perform(as(account, post("/api/bicycles"), """
				{"fleetId":"mober-bike-0099","hubIdentifier":"hub-forum"}"""))
				.andExpect(status().isForbidden());
		mvc.perform(as(account, patch("/api/bicycles/mober-bike-0001/status"), "{\"status\":\"RETIRADA\"}"))
				.andExpect(status().isForbidden());

		verifyNoInteractions(service);
	}

	// ---- utilitários ----

	private static String hub(String identifier, String name, String latitude, String longitude, String capacity) {
		return """
				{"identifier":"%s","name":"%s","latitude":%s,"longitude":%s,"capacity":%s}"""
				.formatted(identifier, name, latitude, longitude, capacity);
	}

	private void account(long id, Role role) {
		when(users.findById(id)).thenReturn(Optional.of(new User("Conta " + id, id + "@mober.test", "hash", role)));
	}

	/** O pedido com o token da conta dada (o mesmo formato que o login emite) e o corpo JSON, se houver. */
	private MockHttpServletRequestBuilder as(long account, MockHttpServletRequestBuilder request, String json) {
		Instant now = Instant.now();
		JwtClaimsSet claims = JwtClaimsSet.builder()
				.subject(Long.toString(account))
				.issuedAt(now)
				.expiresAt(now.plusSeconds(300))
				.build();
		String token = jwtEncoder
				.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims))
				.getTokenValue();
		request.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
		if (json != null) {
			request.contentType(MediaType.APPLICATION_JSON).content(json);
		}
		return request;
	}
}
