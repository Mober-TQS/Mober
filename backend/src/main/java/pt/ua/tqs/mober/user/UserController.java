package pt.ua.tqs.mober.user;

import io.swagger.v3.oas.annotations.media.Schema;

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

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import pt.ua.tqs.mober.OpenApiConfig;

/**
 * Registo e gestão de contas (US-ADM-03). As permissões por rota estão em {@link SecurityConfig}.
 * A tag fica em cada método: o registo público pertence à "Autenticação" e uma tag na classe juntava-se à dele.
 */
@RestController
class UserController {

	private static final String TAG = "Utilizadores";
	private static final String TAG_DESCRIPTION = "Perfil da sessão ativa (qualquer conta) e gestão de contas (ADMIN)";

	private static final int BCRYPT_MAX_BYTES = 72;

	/** O role só é considerado quando é um administrador a criar a conta. */
	@Schema(description = "Dados de uma conta nova")
	record NewUser(
			@Schema(description = "Nome, até 255 caracteres") @NotBlank @Size(max = 255) String name,
			@Schema(description = "Email, único, até 254 caracteres") @NotBlank @Email @Size(max = 254) String email,
			@Schema(description = "Password, de 8 a 72 bytes") @NotNull @Size(min = 8, max = BCRYPT_MAX_BYTES) String password,
			@Schema(description = "Perfil; só considerado quando um ADMIN cria a conta (no registo público é sempre COURIER)") Role role) {
	}

	/** Os campos omitidos ficam como estão. */
	@Schema(description = "Alterações à conta; os campos omitidos ficam como estão")
	record UserUpdate(
			@Schema(description = "Novo perfil") Role role,
			@Schema(description = "Se a conta fica suspensa (sem acesso)") Boolean suspended) {
	}

	private final UserRepository users;
	private final PasswordEncoder passwordEncoder;

	UserController(UserRepository users, PasswordEncoder passwordEncoder) {
		this.users = users;
		this.passwordEncoder = passwordEncoder;
	}

	@PostMapping("/api/auth/register")
	@Operation(tags = "Autenticação", summary = "Registar uma conta de estafeta",
			description = "Rota pública; a conta fica sempre com o perfil COURIER.")
	@ApiResponse(responseCode = "201", description = "Conta criada.")
	@ApiResponse(responseCode = "400", description = "Dados inválidos ou password demasiado longa.")
	@ApiResponse(responseCode = "409", description = "Já existe uma conta com este email.")
	@ResponseStatus(HttpStatus.CREATED)
	User register(@Valid @RequestBody NewUser request) {
		return save(request, Role.COURIER);
	}

	@Tag(name = TAG, description = TAG_DESCRIPTION)
	@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
	@GetMapping("/api/users/me")
	@Operation(summary = "Consultar o perfil da sessão ativa", description = "Qualquer conta com sessão; a conta é a do token.")
	@ApiResponse(responseCode = "200", description = "Conta da sessão.")
	User me(@AuthenticationPrincipal Jwt token) {
		return users.findById(Long.valueOf(token.getSubject())).orElseThrow();
	}

	@Tag(name = TAG, description = TAG_DESCRIPTION)
	@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
	@GetMapping("/api/users")
	@Operation(summary = "Listar todas as contas (ADMIN)", description = "Inclui as contas suspensas; nunca inclui a password.")
	@ApiResponse(responseCode = "200", description = "Todas as contas.")
	List<User> list() {
		return users.findAll();
	}

	@Tag(name = TAG, description = TAG_DESCRIPTION)
	@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
	@PostMapping("/api/users")
	@Operation(summary = "Criar uma conta com qualquer perfil (ADMIN)",
			description = "Ao contrário do registo público, o perfil (COURIER, OPERATOR ou ADMIN) é obrigatório.")
	@ApiResponse(responseCode = "201", description = "Conta criada.")
	@ApiResponse(responseCode = "400", description = "Dados inválidos ou perfil em falta.")
	@ApiResponse(responseCode = "409", description = "Já existe uma conta com este email.")
	@ResponseStatus(HttpStatus.CREATED)
	User create(@Valid @RequestBody NewUser request) {
		if (request.role() == null) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "O role é obrigatório");
		}
		return save(request, request.role());
	}

	@Tag(name = TAG, description = TAG_DESCRIPTION)
	@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH)
	@PatchMapping("/api/users/{id}")
	@Operation(summary = "Alterar o perfil ou suspender uma conta (ADMIN)",
			description = "Os campos omitidos ficam como estão. Não é possível alterar a própria conta.")
	@ApiResponse(responseCode = "200", description = "Conta atualizada.")
	@ApiResponse(responseCode = "404", description = "Conta inexistente.")
	@ApiResponse(responseCode = "409", description = "Tentativa de alterar a própria conta.")
	User update(@Parameter(description = "Identificador da conta") @PathVariable Long id, @RequestBody UserUpdate request, @AuthenticationPrincipal Jwt token) {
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
