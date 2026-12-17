package pt.ua.tqs.mober.dashboard;

import java.time.Instant;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import pt.ua.tqs.mober.dashboard.AdminDashboardService.Dashboard;
import pt.ua.tqs.mober.dashboard.AdminDashboardService.Platform;
import pt.ua.tqs.mober.dashboard.AdminDashboardService.Telemetry;
import pt.ua.tqs.mober.user.Role;
import pt.ua.tqs.mober.user.SecurityConfig;
import pt.ua.tqs.mober.user.User;
import pt.ua.tqs.mober.user.UserRepository;

import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Contrato HTTP do painel e quem lhe acede (BR-DASH-07), com a segurança real e o serviço simulado. Os campos da
 * frota e dos tickets são verificados no JSON pelo {@code painel_global.feature}.
 */
@WebMvcTest(AdminDashboardController.class)
@Import(SecurityConfig.class)
class AdminDashboardControllerTest {

	private static final Instant NOW = Instant.parse("2026-12-12T10:00:00Z");

	@Autowired
	MockMvc mvc;

	@Autowired
	JwtEncoder encoder;

	@MockitoBean
	AdminDashboardService service;

	@MockitoBean
	UserRepository users;

	@Test
	void theAdministratorSeesThePlatformStatusInTheAgreedFormat() throws Exception {
		when(service.snapshot()).thenReturn(new Dashboard(NOW, null,
				new Platform(ServiceStatus.UP,
						new Telemetry(TelemetryStatus.DEGRADADO, NOW.minusSeconds(2), 2, 60)),
				null));

		send(Role.ADMIN)
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.generatedAt").value("2026-12-12T10:00:00Z"))
				.andExpect(jsonPath("$.platform.mqttBroker").value("UP"))
				.andExpect(jsonPath("$.platform.telemetry.status").value("DEGRADADO"))
				.andExpect(jsonPath("$.platform.telemetry.lastReadingAt").value("2026-12-12T09:59:58Z"))
				.andExpect(jsonPath("$.platform.telemetry.staleBicycles").value(2))
				.andExpect(jsonPath("$.platform.telemetry.staleAfterSeconds").value(60));
	}

	@ParameterizedTest
	@EnumSource(value = Role.class, names = "ADMIN", mode = EnumSource.Mode.EXCLUDE)
	void onlyTheAdministratorSeesTheDashboard(Role role) throws Exception {
		send(role).andExpect(status().isForbidden());

		verifyNoInteractions(service);
	}

	@Test
	void withoutATokenTheDashboardAsksForAuthentication() throws Exception {
		mvc.perform(get("/api/admin/dashboard")).andExpect(status().isUnauthorized());

		verifyNoInteractions(service);
	}

	private ResultActions send(Role role) throws Exception {
		when(users.findById(5L)).thenReturn(Optional.of(new User("Conta", "conta@mober.test", "hash", role)));
		JwtClaimsSet claims = JwtClaimsSet.builder().subject("5").expiresAt(Instant.now().plusSeconds(60)).build();
		JwsHeader header = JwsHeader.with(MacAlgorithm.HS256).build();
		return mvc.perform(get("/api/admin/dashboard").header("Authorization",
				"Bearer " + encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue()));
	}
}
