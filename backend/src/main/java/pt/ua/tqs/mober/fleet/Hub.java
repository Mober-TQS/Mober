package pt.ua.tqs.mober.fleet;

import java.math.BigDecimal;

import org.hibernate.annotations.Check;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

@Entity
@Table(name = "hubs")
@Check(constraints = "capacidade > 0 and latitude between -90 and 90 and longitude between -180 and 180")
public class Hub {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@NotBlank
	@Column(name = "nome", nullable = false)
	private String nome;

	@NotNull
	@DecimalMin("-90")
	@DecimalMax("90")
	@Column(nullable = false, precision = 10, scale = 7)
	private BigDecimal latitude;

	@NotNull
	@DecimalMin("-180")
	@DecimalMax("180")
	@Column(nullable = false, precision = 10, scale = 7)
	private BigDecimal longitude;

	@Min(1)
	@Column(nullable = false)
	private int capacidade;

	@Column(nullable = false)
	private boolean ativo;

	protected Hub() {
	}

	public Hub(String nome, BigDecimal latitude, BigDecimal longitude, int capacidade, boolean ativo) {
		this.nome = nome;
		this.latitude = latitude;
		this.longitude = longitude;
		this.capacidade = capacidade;
		this.ativo = ativo;
	}

	public Long getId() {
		return id;
	}

	public String getNome() {
		return nome;
	}

	public BigDecimal getLatitude() {
		return latitude;
	}

	public BigDecimal getLongitude() {
		return longitude;
	}

	public boolean isAtivo() {
		return ativo;
	}
}
