package pt.ua.tqs.mober.user;

import java.time.Duration;
import java.time.Instant;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import pt.ua.tqs.mober.OpenApiConfig;

@Tag(name = "Autenticação", description = "Início e renovação de sessão JWT")
@RestController
@RequestMapping("/api/auth")
class AuthController {

	// Cobre um turno de trabalho completo (SLO-02)
	private static final Duration TOKEN_LIFETIME = Duration.ofHours(12);

	record LoginRequest(@NotBlank @Email String email, @NotBlank String password) {
	}

	record TokenResponse(String token, Instant expiresAt, User user) {
	}

	private final UserRepository users;
	private final PasswordEncoder passwordEncoder;
	private final JwtEncoder jwtEncoder;

	AuthController(UserRepository users, PasswordEncoder passwordEncoder, JwtEncoder jwtEncoder) {
		this.users = users;
		this.passwordEncoder = passwordEncoder;
		this.jwtEncoder = jwtEncoder;
	}

	@PostMapping("/login")
	TokenResponse login(@Valid @RequestBody LoginRequest request) {
		User user = users.findByEmail(User.normalizeEmail(request.email()))
				.filter(account -> passwordEncoder.matches(request.password(), account.getPasswordHash()))
				.orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED));
		// Só depois de validar a password, para não revelar o estado de contas alheias
		if (user.isSuspended()) {
			throw new ResponseStatusException(HttpStatus.LOCKED);
		}
		return issueToken(user);
	}

	/** Renovação: troca um token ainda válido por um novo. */
	@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
	@PostMapping("/refresh")
	TokenResponse refresh(@AuthenticationPrincipal Jwt token) {
		return issueToken(users.findById(Long.valueOf(token.getSubject())).orElseThrow());
	}

	private TokenResponse issueToken(User user) {
		Instant now = Instant.now();
		Instant expiresAt = now.plus(TOKEN_LIFETIME);
		JwtClaimsSet claims = JwtClaimsSet.builder()
				.subject(user.getId().toString())
				.issuedAt(now)
				.expiresAt(expiresAt)
				.build();
		String token = jwtEncoder
				.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims))
				.getTokenValue();
		return new TokenResponse(token, expiresAt, user);
	}
}
