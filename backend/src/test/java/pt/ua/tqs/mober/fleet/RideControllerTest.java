package pt.ua.tqs.mober.fleet;

import java.time.Instant;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.server.ResponseStatusException;

import pt.ua.tqs.mober.user.Role;
import pt.ua.tqs.mober.user.SecurityConfig;
import pt.ua.tqs.mober.user.User;
import pt.ua.tqs.mober.user.UserRepository;

import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Contrato HTTP do levantamento e permissões (BR-EST08-08), com a segurança real e o serviço simulado. */
@WebMvcTest({RideController.class, ActiveRideController.class})
@Import(SecurityConfig.class)
class RideControllerTest {

	private static final RideService.RideView RIDE = new RideService.RideView(3L, "bike-1",
			new RideService.HubView("hub-forum", "Fórum"), Instant.parse("2026-12-10T10:00:00Z"));

	@Autowired
	MockMvc mvc;

	@Autowired
	JwtEncoder encoder;

	@MockitoBean
	RideService service;

	@MockitoBean
	RideReturnService returnService;

	@MockitoBean
	DepositAuthorizationRepository deposits;

	@MockitoBean
	UserRepository users;

	@MockitoBean
	java.time.Clock clock;

	@MockitoBean
	UsageRepository usages;

	@MockitoBean
	UsagePeriodRepository periods;

	@Test
	void picksUpTheBicycleOfTheCourierInTheToken() throws Exception {
		when(service.pickUp(5L)).thenReturn(new RideService.ReservedPickup(RIDE, null));

		send(Role.COURIER, post("/api/rides"))
				.andExpect(status().isCreated())
				.andExpect(jsonPath("$.id").value(3))
				.andExpect(jsonPath("$.bicycleFleetId").value("bike-1"))
				.andExpect(jsonPath("$.hub.identifier").value("hub-forum"))
				.andExpect(jsonPath("$.startedAt").value("2026-12-10T10:00:00Z"));
	}

	@Test
	void aRefusedPickUpIsAnswered409WithItsCode() throws Exception {
		when(service.pickUp(5L)).thenThrow(new RideConflict("RIDE_ALREADY_OPEN", "Já tens uma viagem em curso."));

		send(Role.COURIER, post("/api/rides"))
				.andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("RIDE_ALREADY_OPEN"))
				.andExpect(jsonPath("$.detail").value("Já tens uma viagem em curso."));
	}

	@Test
	void anInvalidReturnRequestIsAnswered400WithAProblemDetail() throws Exception {
		when(returnService.returnRide(5L, "hub-forum", "chave"))
				.thenThrow(new ResponseStatusException(HttpStatus.BAD_REQUEST, "A chave de idempotência excede 121 caracteres."));

		send(Role.COURIER, post("/api/rides/me/return")
				.header("Idempotency-Key", "chave")
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"hubId\":\"hub-forum\"}"))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.status").value(400))
				.andExpect(jsonPath("$.detail").value("A chave de idempotência excede 121 caracteres."));
	}

	@Test
	void showsTheOpenRide() throws Exception {
		Usage usage = org.mockito.Mockito.mock(Usage.class);
		UsagePeriod period = org.mockito.Mockito.mock(UsagePeriod.class);
		Bicycle bicycle = org.mockito.Mockito.mock(Bicycle.class);
		when(usage.getId()).thenReturn(3L);
		when(usage.getPricePerKm()).thenReturn(new java.math.BigDecimal("0.07"));
		when(period.getBicycle()).thenReturn(bicycle);
		when(period.getPickupHub()).thenReturn(new Hub("hub-forum", "Fórum", java.math.BigDecimal.ZERO, java.math.BigDecimal.ZERO, 3));
		when(bicycle.getFleetId()).thenReturn("bike-1");
		when(usages.findByActiveUserId(5L)).thenReturn(Optional.of(usage));
		when(periods.findByActiveUsageId(3L)).thenReturn(Optional.of(period));

		send(Role.COURIER, get("/api/rides/me/active"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.bicycleFleetId").value("bike-1"));
	}

	@Test
	void withoutAnOpenRideThereIsNoContent() throws Exception {
		when(usages.findByActiveUserId(5L)).thenReturn(Optional.empty());

		send(Role.COURIER, get("/api/rides/me/active")).andExpect(status().isNoContent());
	}

	@ParameterizedTest
	@EnumSource(names = { "ADMIN", "OPERATOR" })
	void otherRolesAreForbidden(Role role) throws Exception {
		send(role, post("/api/rides")).andExpect(status().isForbidden());
		send(role, get("/api/rides/me/active")).andExpect(status().isForbidden());

		verifyNoInteractions(service);
	}

	@Test
	void withoutATokenEveryRequestIsUnauthorized() throws Exception {
		mvc.perform(post("/api/rides")).andExpect(status().isUnauthorized());
		mvc.perform(get("/api/rides/me/active")).andExpect(status().isUnauthorized());

		verifyNoInteractions(service);
	}

	private ResultActions send(Role role, MockHttpServletRequestBuilder request) throws Exception {
		when(users.findById(5L)).thenReturn(Optional.of(new User("Conta", "conta@mober.test", "hash", role)));
		JwtClaimsSet claims = JwtClaimsSet.builder().subject("5").expiresAt(Instant.now().plusSeconds(60)).build();
		JwsHeader header = JwsHeader.with(MacAlgorithm.HS256).build();
		request.header("Authorization",
				"Bearer " + encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue());
		return mvc.perform(request);
	}
}
