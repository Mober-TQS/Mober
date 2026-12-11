package pt.ua.tqs.mober.user;

import java.nio.charset.StandardCharsets;
import java.util.List;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import pt.ua.tqs.mober.OpenApiConfig;

/** Registo e gestão de contas (US-ADM-03). As permissões por rota estão em {@link SecurityConfig}. */
@Tag(name = "Utilizadores", description = "Registo público de estafetas, perfil ativo e gestão de contas (ADMIN)")
@RestController
class UserController {

	private static final int BCRYPT_MAX_BYTES = 72;

	/** O role só é considerado quando é um administrador a criar a conta. */
	record NewUser(
			@NotBlank @Size(max = 255) String name,
			@NotBlank @Email @Size(max = 254) String email,
			@NotNull @Size(min = 8, max = BCRYPT_MAX_BYTES) String password,
			Role role) {
	}

	/** Os campos omitidos ficam como estão. */
	record UserUpdate(Role role, Boolean suspended) {
	}

	private final UserRepository users;
	private final PasswordEncoder passwordEncoder;

	UserController(UserRepository users, PasswordEncoder passwordEncoder) {
		this.users = users;
		this.passwordEncoder = passwordEncoder;
	}

	@PostMapping("/api/auth/register")
	@ResponseStatus(HttpStatus.CREATED)
	User register(@Valid @RequestBody NewUser request) {
		return save(request, Role.COURIER);
	}

	@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
	@GetMapping("/api/users/me")
	User me(@AuthenticationPrincipal Jwt token) {
		return users.findById(Long.valueOf(token.getSubject())).orElseThrow();
	}

	@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
	@GetMapping("/api/users")
	List<User> list() {
		return users.findAll();
	}

	@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
	@PostMapping("/api/users")
	@ResponseStatus(HttpStatus.CREATED)
	User create(@Valid @RequestBody NewUser request) {
		if (request.role() == null) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "O role é obrigatório");
		}
		return save(request, request.role());
	}

	@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
	@PatchMapping("/api/users/{id}")
	User update(@PathVariable Long id, @RequestBody UserUpdate request, @AuthenticationPrincipal Jwt token) {
		// Evita que o único administrador se bloqueie a si próprio
		if (id.toString().equals(token.getSubject())) {
			throw new ResponseStatusException(HttpStatus.CONFLICT, "Não é possível alterar a própria conta");
		}
		User user = users.findById(id)
				.orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
		if (request.role() != null) {
			user.setRole(request.role());
		}
		if (request.suspended() != null) {
			user.setSuspended(request.suspended());
		}
		return users.save(user);
	}

	private User save(NewUser request, Role role) {
		// O @Size conta caracteres, mas o limite do BCrypt é em bytes
		if (request.password().getBytes(StandardCharsets.UTF_8).length > BCRYPT_MAX_BYTES) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Password demasiado longa");
		}
		User user = new User(request.name(), request.email(), passwordEncoder.encode(request.password()), role);
		try {
			return users.save(user);
		} catch (DataIntegrityViolationException e) {
			// A restrição unique do email também protege contra registos simultâneos
			throw new ResponseStatusException(HttpStatus.CONFLICT, "Email já registado", e);
		}
	}
}
