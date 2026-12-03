package pt.ua.tqs.mober.fleet;

import java.math.BigDecimal;

import org.hibernate.annotations.Check;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

@Entity
@Table(name = "bikes")
@Check(constraints = "(nivel_bateria is null or nivel_bateria between 0 and 100) "
		+ "and (estado_operacional not in ('MANUTENCAO', 'RETIRADA') or hub_atual_id is null)")
public class Bike {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@NotBlank
	@Column(name = "identificador_frota", nullable = false, unique = true)
	private String identificadorFrota;

	@ManyToOne(fetch = FetchType.LAZY)
	@JoinColumn(name = "hub_atual_id")
	private Hub hubAtual;

	@NotNull
	@Enumerated(EnumType.STRING)
	@Column(name = "estado_operacional", nullable = false)
	private BikeState estadoOperacional;

	@DecimalMin("0")
	@DecimalMax("100")
	@Column(name = "nivel_bateria", columnDefinition = "numeric")
	private BigDecimal nivelBateria;

	@Column(name = "impedida_avaria", nullable = false)
	private boolean impedidaAvaria;

	protected Bike() {
	}

	public Bike(String identificadorFrota, Hub hubAtual, BikeState estadoOperacional,
			BigDecimal nivelBateria, boolean impedidaAvaria) {
		this.identificadorFrota = identificadorFrota;
		this.hubAtual = hubAtual;
		this.estadoOperacional = estadoOperacional;
		this.nivelBateria = nivelBateria;
		this.impedidaAvaria = impedidaAvaria;
	}

	public Long getId() {
		return id;
	}

	public Hub getHubAtual() {
		return hubAtual;
	}

	public BikeState getEstadoOperacional() {
		return estadoOperacional;
	}

	public BigDecimal getNivelBateria() {
		return nivelBateria;
	}

	public boolean isImpedidaAvaria() {
		return impedidaAvaria;
	}
}
