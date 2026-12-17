package pt.ua.tqs.mober.user;

import java.util.Locale;

import com.fasterxml.jackson.annotation.JsonIgnore;

import io.swagger.v3.oas.annotations.media.Schema;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "users") // "user" é palavra reservada em PostgreSQL
@Schema(description = "Conta de utilizador (sem a password)")
public class User {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	@Schema(description = "Identificador da conta")
	private Long id;

	@Column(nullable = false)
	@Schema(description = "Nome")
	private String name;

	@Column(nullable = false, unique = true)
	@Schema(description = "Email, em minúsculas")
	private String email;

	@JsonIgnore
	@Column(nullable = false)
	private String passwordHash;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	@Schema(description = "Perfil da conta")
	private Role role;

	@Column(nullable = false)
	@Schema(description = "Se a conta está suspensa (sem acesso)")
	private boolean suspended;

	protected User() {
		// exigido pelo JPA
	}

	public User(String name, String email, String passwordHash, Role role) {
		this.name = name;
		this.email = normalizeEmail(email);
		this.passwordHash = passwordHash;
		this.role = role;
	}

	static String normalizeEmail(String email) {
		return email.toLowerCase(Locale.ROOT);
	}

	public Long getId() {
		return id;
	}

	public String getName() {
		return name;
	}

	public String getEmail() {
		return email;
	}

	public String getPasswordHash() {
		return passwordHash;
	}

	public Role getRole() {
		return role;
	}

	void setRole(Role role) {
		this.role = role;
	}

	public boolean isSuspended() {
		return suspended;
	}

	void setSuspended(boolean suspended) {
		this.suspended = suspended;
	}
}
