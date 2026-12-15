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
	RideLockService rideLocks;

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
				.andExpect(jsonPath("$.bicycleFleetId").value("bike-1"))
				.andExpect(jsonPath("$.lockState").value("UNKNOWN"));
	}

	@Test
	void locksAndUnlocksActiveRideForCourier() throws Exception {
		when(rideLocks.lock(5L)).thenReturn(new RideLockService.RideLockView("bike-1", "EM_USO", "LOCKED"));
		when(rideLocks.unlock(5L)).thenReturn(new RideLockService.RideLockView("bike-1", "EM_USO", "UNLOCKED"));

		send(Role.COURIER, post("/api/rides/me/lock"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.bicycleFleetId").value("bike-1"))
				.andExpect(jsonPath("$.bicycleStatus").value("EM_USO"))
				.andExpect(jsonPath("$.lockState").value("LOCKED"));

		send(Role.COURIER, post("/api/rides/me/unlock"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.bicycleFleetId").value("bike-1"))
				.andExpect(jsonPath("$.bicycleStatus").value("EM_USO"))
				.andExpect(jsonPath("$.lockState").value("UNLOCKED"));
	}

	@Test
	void lockReturns404WhenThereIsNoActiveRideAnd409OnCriticalBatteryUnlock() throws Exception {
		when(rideLocks.lock(5L)).thenThrow(new RideNotFound("ACTIVE_RIDE_NOT_FOUND", "Não tens nenhuma viagem ativa."));
		when(rideLocks.unlock(5L)).thenThrow(new RideConflict("CRITICAL_BATTERY",
				"Bateria crítica (5% ou menos): o desbloqueio foi impedido por segurança."));

		send(Role.COURIER, post("/api/rides/me/lock"))
				.andExpect(status().isNotFound())
				.andExpect(jsonPath("$.code").value("ACTIVE_RIDE_NOT_FOUND"));

		send(Role.COURIER, post("/api/rides/me/unlock"))
				.andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("CRITICAL_BATTERY"));
	}

	@Test
	void unlockReturns409WithVehicleFaultCodeWhenBikeReportsFault() throws Exception {
		when(rideLocks.unlock(5L)).thenThrow(new RideConflict("VEHICLE_FAULT",
				"Não foi possível desbloquear a bicicleta devido a uma avaria. Reporta a avaria."));

		send(Role.COURIER, post("/api/rides/me/unlock"))
				.andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("VEHICLE_FAULT"))
				.andExpect(jsonPath("$.detail")
						.value("Não foi possível desbloquear a bicicleta devido a uma avaria. Reporta a avaria."));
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
		send(role, post("/api/rides/me/lock")).andExpect(status().isForbidden());
		send(role, post("/api/rides/me/unlock")).andExpect(status().isForbidden());

		verifyNoInteractions(service, rideLocks);
	}

	@Test
	void withoutATokenEveryRequestIsUnauthorized() throws Exception {
		mvc.perform(post("/api/rides")).andExpect(status().isUnauthorized());
		mvc.perform(get("/api/rides/me/active")).andExpect(status().isUnauthorized());
		mvc.perform(post("/api/rides/me/lock")).andExpect(status().isUnauthorized());
		mvc.perform(post("/api/rides/me/unlock")).andExpect(status().isUnauthorized());

		verifyNoInteractions(service, rideLocks);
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
