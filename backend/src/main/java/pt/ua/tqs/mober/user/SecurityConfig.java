package pt.ua.tqs.mober.user;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.List;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.web.SecurityFilterChain;

import jakarta.servlet.DispatcherType;

@Configuration
@EnableWebSecurity
public class SecurityConfig {

	private static final int MIN_SECRET_BYTES = 32; // mínimo exigido pelo HS256
	private static final SecureRandom RANDOM = new SecureRandom();

	@Bean
	SecurityFilterChain securityFilterChain(HttpSecurity http, UserRepository users) {
		return http
				// API stateless: o token vai no cabeçalho Authorization, não em cookies
				.csrf(csrf -> csrf.disable())
				.sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
				.authorizeHttpRequests(requests -> requests
						.dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
						// Páginas e recursos estáticos são públicos: os dados continuam protegidos pela API
						.requestMatchers("/", "/*.html", "/css/**", "/js/**", "/img/**")
						.permitAll()
						.requestMatchers("/api/status", "/actuator/health", "/actuator/prometheus", "/v3/api-docs/**", "/swagger-ui/**", "/swagger-ui.html")
						.permitAll()
						.requestMatchers(HttpMethod.POST, "/api/auth/register", "/api/auth/login").permitAll()
						.requestMatchers("/api/users/me").authenticated()
						.requestMatchers("/api/users/**").hasRole(Role.ADMIN.name())
						// Tarifas (US-ADM-04): qualquer conta consulta; só o administrador altera
						.requestMatchers(HttpMethod.GET, "/api/pricing").authenticated()
						.requestMatchers("/api/pricing").hasRole(Role.ADMIN.name())
						.requestMatchers("/api/admin/**").hasRole(Role.ADMIN.name())
						.requestMatchers("/api/reservations/**").hasRole(Role.COURIER.name())
						.requestMatchers("/api/rides/**", "/api/payments/**", "/api/fault-reports").hasRole(Role.COURIER.name())
						.requestMatchers("/api/pickup-reviews/**").hasAnyRole(Role.ADMIN.name(), Role.OPERATOR.name())
            .requestMatchers(HttpMethod.GET, "/api/hubs/availability", "/api/hubs/availability/replacements").authenticated()
						// Frota (US-ADM-01): o administrador gere; o operador consulta e, no rebalanceamento
						// (US-OP-03), move bicicletas e regista a bateria. Esta regra tem de vir antes da geral.
						.requestMatchers(HttpMethod.PATCH, "/api/bicycles/*/hub", "/api/bicycles/*/battery")
						.hasAnyRole(Role.ADMIN.name(), Role.OPERATOR.name())
						.requestMatchers(HttpMethod.GET, "/api/hubs/**", "/api/bicycles/**")
						.hasAnyRole(Role.ADMIN.name(), Role.OPERATOR.name())
						.requestMatchers("/api/hubs/**", "/api/bicycles/**").hasRole(Role.ADMIN.name())
						// Tickets: consulta para ADMIN e OPERATOR (US-ADM-02, US-OP-01), assunção e fecho para OPERATOR
						// (US-OP-01, US-OP-02), gestão para ADMIN
						.requestMatchers(HttpMethod.GET, "/api/tickets/**")
						.hasAnyRole(Role.ADMIN.name(), Role.OPERATOR.name())
						.requestMatchers(HttpMethod.PATCH, "/api/tickets/*/claim", "/api/tickets/*/close")
						.hasRole(Role.OPERATOR.name())
						.requestMatchers("/api/tickets/**").hasRole(Role.ADMIN.name())
						.anyRequest().authenticated())
				// 401 e 403 com o mesmo corpo application/problem+json do resto da API
				.exceptionHandling(errors -> errors
						.authenticationEntryPoint(ProblemSecurityResponses.authenticationEntryPoint())
						.accessDeniedHandler(ProblemSecurityResponses.accessDeniedHandler()))
				.oauth2ResourceServer(server -> server
						.authenticationEntryPoint(ProblemSecurityResponses.authenticationEntryPoint())
						.accessDeniedHandler(ProblemSecurityResponses.accessDeniedHandler())
						.jwt(jwt -> jwt.jwtAuthenticationConverter(token -> authenticate(token, users))))
				.build();
	}

	/**
	 * O role e o estado da conta são lidos da base de dados em cada pedido, para que
	 * uma suspensão ou mudança de role tenha efeito sem esperar que o token expire.
	 */
	private static AbstractAuthenticationToken authenticate(Jwt token, UserRepository users) {
		User user = users.findById(Long.valueOf(token.getSubject()))
				.filter(account -> !account.isSuspended())
				.orElseThrow(() -> new InvalidBearerTokenException("Conta inexistente ou suspensa"));
		return new JwtAuthenticationToken(token,
				List.of(new SimpleGrantedAuthority("ROLE_" + user.getRole().name())));
	}

	@Bean
	SecretKey jwtKey(@Value("${mober.jwt.secret:}") String secret) {
		byte[] bytes = secret.getBytes(StandardCharsets.UTF_8);
		if (secret.isBlank()) {
			// Sem segredo configurado: os tokens deixam de ser válidos quando a aplicação reinicia
			bytes = new byte[MIN_SECRET_BYTES];
			RANDOM.nextBytes(bytes);
		} else if (bytes.length < MIN_SECRET_BYTES) {
			throw new IllegalStateException("MOBER_JWT_SECRET tem de ter pelo menos 32 bytes");
		}
		return new SecretKeySpec(bytes, "HmacSHA256");
	}

	@Bean
	JwtEncoder jwtEncoder(SecretKey jwtKey) {
		return NimbusJwtEncoder.withSecretKey(jwtKey).algorithm(MacAlgorithm.HS256).build();
	}

	@Bean
	JwtDecoder jwtDecoder(SecretKey jwtKey) {
		return NimbusJwtDecoder.withSecretKey(jwtKey).macAlgorithm(MacAlgorithm.HS256).build();
	}

	@Bean
	PasswordEncoder passwordEncoder() {
		return new BCryptPasswordEncoder();
	}

	/** Cria o primeiro administrador, se MOBER_ADMIN_EMAIL e MOBER_ADMIN_PASSWORD estiverem definidos. */
	@Bean
	ApplicationRunner initialAdmin(UserRepository users, PasswordEncoder encoder,
			@Value("${mober.admin.email:}") String email,
			@Value("${mober.admin.password:}") String password) {
		return args -> {
			if (!email.isBlank() && !password.isBlank()
					&& users.findByEmail(User.normalizeEmail(email)).isEmpty()) {
				users.save(new User("Administrador", email, encoder.encode(password), Role.ADMIN));
			}
		};
	}
}
