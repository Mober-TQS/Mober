package pt.ua.tqs.mober.availability;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;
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

@WebMvcTest(HubAvailabilityController.class)
@Import(SecurityConfig.class)
class HubAvailabilityControllerTest {
	@Autowired MockMvc mvc;
	@Autowired JwtEncoder encoder;
	@MockitoBean UserRepository users;
	@MockitoBean HubAvailabilityService.Source source;

	@Test
	void authenticationIsRequired() throws Exception {
		mvc.perform(get("/api/hubs/availability")).andExpect(status().isUnauthorized());
	}

	@Test
	void returnsRealServiceResultWithExplicitCounts() throws Exception {
		User user = new User("Estafeta", "courier@mober.test", "hash", Role.COURIER);
		when(users.findById(1L)).thenReturn(Optional.of(user));
		var claims = JwtClaimsSet.builder().subject("1").issuedAt(Instant.now())
				.expiresAt(Instant.now().plusSeconds(600)).build();
		String token = encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims))
				.getTokenValue();
		when(source.findHubs()).thenReturn(List.of(
				new HubAvailabilityService.Hub(1, "Central", new BigDecimal("40.6"), new BigDecimal("-8.6"), true),
				new HubAvailabilityService.Hub(2, "Vazio", BigDecimal.ZERO, BigDecimal.ZERO, true)));
		when(source.findBikes()).thenReturn(List.of(
				new HubAvailabilityService.Bike(10, 1L, "DISPONIVEL", false, new BigDecimal("75")),
				new HubAvailabilityService.Bike(11, 1L, "DISPONIVEL", false, new BigDecimal("74"))));

		mvc.perform(get("/api/hubs/availability").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$[0].name").value("Central"))
				.andExpect(jsonPath("$[0].latitude").value(40.6))
				.andExpect(jsonPath("$[0].availableCount").value(1))
				.andExpect(jsonPath("$[0].bikes[0].id").value(10))
				.andExpect(jsonPath("$[0].bikes[0].battery").value(75))
				.andExpect(jsonPath("$[1].availableCount").value(0))
				.andExpect(jsonPath("$[1].bikes").isEmpty());
	}

	@Test
	void missingSourceReturnsServiceUnavailable() {
		@SuppressWarnings("unchecked")
		ObjectProvider<HubAvailabilityService.Source> provider = mock(ObjectProvider.class);
		var controller = new HubAvailabilityController(provider, new BigDecimal("75"));
		assertThatThrownBy(() -> controller.availability(null, null)).isInstanceOfSatisfying(ResponseStatusException.class,
				ex -> assertThat(ex.getStatusCode().value()).isEqualTo(503));
	}

	@Test
	void ordersByDistanceAndRejectsInvalidCoordinates() {
		@SuppressWarnings("unchecked")
		ObjectProvider<HubAvailabilityService.Source> provider = mock(ObjectProvider.class);
		var data = mock(HubAvailabilityService.Source.class);
		when(provider.getIfAvailable()).thenReturn(data);
		when(data.findHubs()).thenReturn(List.of(
				new HubAvailabilityService.Hub(1, "Longe", BigDecimal.ONE, BigDecimal.ZERO, true),
				new HubAvailabilityService.Hub(2, "Perto", BigDecimal.ZERO, BigDecimal.ZERO, true)));
		when(data.findBikes()).thenReturn(List.of());
		var controller = new HubAvailabilityController(provider, new BigDecimal("75"));
		var result = controller.availability(0.0, 0.0);
		assertThat(result).extracting(HubAvailabilityController.HubResponse::name).containsExactly("Perto", "Longe");
		assertThat(result.get(0).distanceKm()).isZero();
		assertThat(result.get(1).distanceKm()).isBetween(111.0, 112.0);
		assertThatThrownBy(() -> controller.availability(91.0, 0.0)).isInstanceOf(ResponseStatusException.class);
		assertThatThrownBy(() -> controller.availability(0.0, null)).isInstanceOf(ResponseStatusException.class);
		assertThatThrownBy(() -> controller.availability(Double.NaN, 0.0)).isInstanceOf(ResponseStatusException.class);
	}
}
