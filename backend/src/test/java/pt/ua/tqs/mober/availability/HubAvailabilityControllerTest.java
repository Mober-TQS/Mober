package pt.ua.tqs.mober.availability;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.server.ResponseStatusException;

import pt.ua.tqs.mober.user.Role;
import pt.ua.tqs.mober.user.SecurityConfig;
import pt.ua.tqs.mober.user.User;
import pt.ua.tqs.mober.user.UserRepository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.hamcrest.Matchers.closeTo;

@WebMvcTest(HubAvailabilityController.class)
@Import(SecurityConfig.class)
class HubAvailabilityControllerTest {
	@Autowired MockMvc mvc;
	@Autowired JwtEncoder encoder;
	@MockitoBean UserRepository users;
	@MockitoBean HubAvailabilityService.Source source;

	@BeforeEach
	void configureSnapshot() {
		when(source.snapshot()).thenAnswer(invocation ->
				new HubAvailabilityService.Snapshot(source.findHubs(), source.findBikes()));
	}

	@Test
	void authenticationIsRequired() throws Exception {
		mvc.perform(get("/api/hubs/availability")).andExpect(status().isUnauthorized());
		mvc.perform(get("/api/hubs/availability/replacements")).andExpect(status().isUnauthorized());
		mvc.perform(get("/api/hubs/availability").header(HttpHeaders.AUTHORIZATION, "Bearer invalid-token"))
				.andExpect(status().isUnauthorized());
	}

	@Test
	void replacementsIncludeOnlyHubsWithEligibleBikesInDistanceOrder() throws Exception {
		String auth = "Bearer " + token();
		when(source.findHubs()).thenReturn(List.of(
				new HubAvailabilityService.Hub("far", "Longe", BigDecimal.ONE, BigDecimal.ZERO, true, 10),
				new HubAvailabilityService.Hub("empty", "Vazio", BigDecimal.ZERO, BigDecimal.ZERO, true, 10),
				new HubAvailabilityService.Hub("near", "Perto", new BigDecimal("0.1"), BigDecimal.ZERO, true, 10),
				new HubAvailabilityService.Hub("inactive", "Inativo", BigDecimal.ZERO, BigDecimal.ZERO, false, 10)));
		when(source.findBikes()).thenReturn(List.of(
				new HubAvailabilityService.Bike("far-bike", "far", true, new BigDecimal("80")),
				new HubAvailabilityService.Bike("near-bike", "near", true, new BigDecimal("75")),
				new HubAvailabilityService.Bike("low", "empty", false, new BigDecimal("74")),
				new HubAvailabilityService.Bike("inactive-bike", "inactive", true, new BigDecimal("90"))));
		mvc.perform(get("/api/hubs/availability/replacements").header(HttpHeaders.AUTHORIZATION, auth)
				.param("latitude", "0").param("longitude", "0"))
				.andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(2))
				.andExpect(jsonPath("$[0].identifier").value("near"))
				.andExpect(jsonPath("$[0].bikes[0].battery").value(75))
				.andExpect(jsonPath("$[1].identifier").value("far"));
		mvc.perform(get("/api/hubs/availability/replacements").header(HttpHeaders.AUTHORIZATION, auth)
				.param("latitude", "91").param("longitude", "0")).andExpect(status().isBadRequest());
		when(source.findBikes()).thenReturn(List.of());
		mvc.perform(get("/api/hubs/availability/replacements").header(HttpHeaders.AUTHORIZATION, auth))
				.andExpect(status().isOk()).andExpect(jsonPath("$").isEmpty());
	}

	private String token() {
		User user = new User("Estafeta", "courier@mober.test", "hash", Role.COURIER);
		when(users.findById(1L)).thenReturn(Optional.of(user));
		var claims = JwtClaimsSet.builder().subject("1").issuedAt(Instant.now())
				.expiresAt(Instant.now().plusSeconds(600)).build();
		return encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims))
				.getTokenValue();
	}

	@Test
	void returnsRealServiceResultWithExplicitCounts() throws Exception {
		String token = token();
		when(source.findHubs()).thenReturn(List.of(
				new HubAvailabilityService.Hub("hub-1", "Central", new BigDecimal("40.6"), new BigDecimal("-8.6"), true, 2),
				new HubAvailabilityService.Hub("hub-2", "Vazio", BigDecimal.ZERO, BigDecimal.ZERO, true, 2),
				new HubAvailabilityService.Hub("hub-3", "Inativo", BigDecimal.ZERO, BigDecimal.ZERO, false, 2)));
		when(source.findBikes()).thenReturn(List.of(
				new HubAvailabilityService.Bike("bike-10", "hub-1", true, new BigDecimal("75")),
				new HubAvailabilityService.Bike("bike-11", "hub-1", false, new BigDecimal("74"))));

		mvc.perform(get("/api/hubs/availability").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$[0].name").value("Central"))
				.andExpect(jsonPath("$[0].latitude").value(40.6))
				.andExpect(jsonPath("$[0].longitude").value(-8.6))
				.andExpect(jsonPath("$[0].availableCount").value(1))
				.andExpect(jsonPath("$[0].freeSlots").value(0))
				.andExpect(jsonPath("$[1].freeSlots").value(2))
				.andExpect(jsonPath("$[0].bikes[0].fleetId").value("bike-10"))
				.andExpect(jsonPath("$[0].bikes[0].battery").value(75))
				.andExpect(jsonPath("$[1].availableCount").value(0))
				.andExpect(jsonPath("$[1].bikes").isEmpty())
				.andExpect(jsonPath("$.length()").value(2));
	}

	@Test
	void acceptsCoordinateBoundariesAndRejectsInvalidInputsOverHttp() throws Exception {
		String auth = "Bearer " + token();
		for (String[] pair : List.of(new String[] {"-90", "-180"}, new String[] {"90", "180"})) {
			mvc.perform(get("/api/hubs/availability").header(HttpHeaders.AUTHORIZATION, auth)
					.param("latitude", pair[0]).param("longitude", pair[1])).andExpect(status().isOk());
		}
		for (String[] pair : List.of(new String[] {"90.0001", "0"}, new String[] {"-90.0001", "0"},
				new String[] {"0", "180.0001"}, new String[] {"0", "-180.0001"},
				new String[] {"NaN", "0"}, new String[] {"0", "Infinity"},
				new String[] {"texto", "0"})) {
			mvc.perform(get("/api/hubs/availability").header(HttpHeaders.AUTHORIZATION, auth)
					.param("latitude", pair[0]).param("longitude", pair[1])).andExpect(status().isBadRequest());
		}
		mvc.perform(get("/api/hubs/availability").header(HttpHeaders.AUTHORIZATION, auth)
				.param("latitude", "0")).andExpect(status().isBadRequest());
		mvc.perform(get("/api/hubs/availability").header(HttpHeaders.AUTHORIZATION, auth)
				.param("longitude", "0")).andExpect(status().isBadRequest());
	}

	@Test
	void sortsAcrossAntimeridianWithStableTiesAndKeepsFarHubs() throws Exception {
		String auth = "Bearer " + token();
		when(source.findHubs()).thenReturn(List.of(
				new HubAvailabilityService.Hub("hub-8", "Longe", BigDecimal.ZERO, BigDecimal.ZERO, true, 2),
				new HubAvailabilityService.Hub("hub-3", "Mesmo local B", BigDecimal.ZERO, new BigDecimal("179.9"), true, 2),
				new HubAvailabilityService.Hub("hub-2", "Mesmo local A", BigDecimal.ZERO, new BigDecimal("179.9"), true, 2),
				new HubAvailabilityService.Hub("hub-4", "Outro lado", BigDecimal.ZERO, new BigDecimal("-179.9"), true, 2)));
		when(source.findBikes()).thenReturn(List.of());
		mvc.perform(get("/api/hubs/availability").header(HttpHeaders.AUTHORIZATION, auth)
				.param("latitude", "0").param("longitude", "179.9"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$[0].identifier").value("hub-2"))
				.andExpect(jsonPath("$[0].distanceKm").value(0.0))
				.andExpect(jsonPath("$[1].identifier").value("hub-3"))
				.andExpect(jsonPath("$[2].identifier").value("hub-4"))
				.andExpect(jsonPath("$[2].distanceKm", closeTo(22.24, 0.1)))
				.andExpect(jsonPath("$[3].identifier").value("hub-8"));
		mvc.perform(get("/api/hubs/availability").header(HttpHeaders.AUTHORIZATION, auth))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$[0].identifier").value("hub-8"))
				.andExpect(jsonPath("$[0].distanceKm").doesNotExist());
	}

	@Test
	void missingSourceReturnsServiceUnavailable() {
		@SuppressWarnings("unchecked")
		ObjectProvider<HubAvailabilityService.Source> provider = mock(ObjectProvider.class);
		var controller = new HubAvailabilityController(provider);
		assertThatThrownBy(() -> controller.availability(null, null)).isInstanceOfSatisfying(ResponseStatusException.class,
				ex -> assertThat(ex.getStatusCode().value()).isEqualTo(503));
	}

	@Test
	void ordersByDistanceAndRejectsInvalidCoordinates() {
		@SuppressWarnings("unchecked")
		ObjectProvider<HubAvailabilityService.Source> provider = mock(ObjectProvider.class);
		var data = mock(HubAvailabilityService.Source.class);
		when(data.snapshot()).thenAnswer(invocation ->
				new HubAvailabilityService.Snapshot(data.findHubs(), data.findBikes()));
		when(provider.getIfAvailable()).thenReturn(data);
		when(data.findHubs()).thenReturn(List.of(
				new HubAvailabilityService.Hub("hub-1", "Longe", BigDecimal.ONE, BigDecimal.ZERO, true, 2),
				new HubAvailabilityService.Hub("hub-2", "Perto", BigDecimal.ZERO, BigDecimal.ZERO, true, 2)));
		when(data.findBikes()).thenReturn(List.of());
		var controller = new HubAvailabilityController(provider);
		var result = controller.availability(0.0, 0.0);
		assertThat(result).extracting(HubAvailabilityController.HubResponse::name).containsExactly("Perto", "Longe");
		assertThat(result.get(0).distanceKm()).isZero();
		assertThat(result.get(1).distanceKm()).isBetween(111.0, 112.0);
		assertThatThrownBy(() -> controller.availability(91.0, 0.0)).isInstanceOf(ResponseStatusException.class);
		assertThatThrownBy(() -> controller.availability(0.0, null)).isInstanceOf(ResponseStatusException.class);
		assertThatThrownBy(() -> controller.availability(Double.NaN, 0.0)).isInstanceOf(ResponseStatusException.class);
	}
}
