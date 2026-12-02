package pt.ua.tqs.mober.fleet;

import java.math.BigDecimal;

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

/** Bicicleta elétrica da frota. Nunca é apagada: a retirada é um estado final que preserva o histórico. */
@Entity
@Table(name = "bicycle")
public class Bicycle {

	/** Bateria mínima (%) para uma bicicleta poder ser reservada ou levantada (valor inicial do Modelo.md). */
	public static final BigDecimal DEFAULT_MIN_BATTERY = new BigDecimal("75");

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	/** Identificador de negócio, imutável; é o que o simulador envia em {@code vehicleId}. */
	@Column(nullable = false, unique = true, updatable = false, length = 64)
	private String fleetId;

	/** Hub cujo lugar a bicicleta ocupa; vazio em viagem, em manutenção ou retirada. */
	@ManyToOne(fetch = FetchType.LAZY)
	@JoinColumn(name = "current_hub_id")
	private Hub currentHub;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private BicycleStatus status;

	/** Desconhecida até chegar a primeira leitura de telemetria: nunca é inventada no registo. */
	@Column(precision = 5, scale = 2)
	private BigDecimal batteryPercent;

	@Column(nullable = false)
	private boolean faultBlocked;

	protected Bicycle() {
		// exigido pelo JPA
	}

	/** Uma bicicleta nova começa sempre {@link BicycleStatus#DISPONIVEL}, num hub. */
	public Bicycle(String fleetId, Hub hub) {
		this.fleetId = fleetId;
		this.currentHub = hub;
		this.status = BicycleStatus.DISPONIVEL;
	}

	/** Elegível para reserva ou levantamento: disponível, num hub, bateria conhecida e suficiente, sem avaria. */
	public boolean isEligibleForBooking(BigDecimal minBattery) {
		return status == BicycleStatus.DISPONIVEL
				&& currentHub != null
				&& !faultBlocked
				&& batteryPercent != null
				&& batteryPercent.compareTo(minBattery) >= 0;
	}

	public boolean isEligibleForBooking() {
		return isEligibleForBooking(DEFAULT_MIN_BATTERY);
	}

	public Long getId() {
		return id;
	}

	public String getFleetId() {
		return fleetId;
	}

	public Hub getCurrentHub() {
		return currentHub;
	}

	void setCurrentHub(Hub currentHub) {
		this.currentHub = currentHub;
	}

	public BicycleStatus getStatus() {
		return status;
	}

	void setStatus(BicycleStatus status) {
		this.status = status;
	}

	public BigDecimal getBatteryPercent() {
		return batteryPercent;
	}

	void setBatteryPercent(BigDecimal batteryPercent) {
		this.batteryPercent = batteryPercent;
	}

	public boolean isFaultBlocked() {
		return faultBlocked;
	}

	void setFaultBlocked(boolean faultBlocked) {
		this.faultBlocked = faultBlocked;
	}
}
