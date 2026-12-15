package pt.ua.tqs.mober.fleet;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;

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

	/** Estado físico do cadeado reportado por resposta MQTT ou telemetria. */
	public enum LockState { UNKNOWN, LOCKED, UNLOCKED }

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

	/**
	 * Desconhecida até chegar a primeira leitura de telemetria ou o primeiro registo do operador depois de uma
	 * troca de bateria: nunca é inventada no registo da bicicleta.
	 */
	@Column(precision = 5, scale = 2)
	private BigDecimal batteryPercent;

	@Enumerated(EnumType.STRING)
	private BatteryAlert batteryAlert;

	/**
	 * Hora do valor atual da bateria, registado pelo operador ou recebido por telemetria; vazio se não houver nenhum.
	 * Vale sempre o mais recente.
	 */
	@Column
	private Instant batteryUpdatedAt;

	@Column(nullable = false)
	private boolean faultBlocked;

	/**
	 * Última avaria comunicada pela bicicleta que já foi tratada; vazia se ela disser que não tem nenhuma. Distingue
	 * uma avaria nova da mesma, repetida em cada leitura. Não impede reservas: isso é {@link #faultBlocked}.
	 */
	@Column(length = 64)
	private String reportedFault;

	@Column
	private Instant reportedFaultAt;

	/** Referência de levantamento pendente; null quando não há operação em curso. */
	@Column(length = 36, unique = true)
	private String pendingPickupKey;

	@Enumerated(EnumType.STRING)
	@Column
	private LockState lockState = LockState.UNKNOWN;

	@Column
	private Double lastLat;

	@Column
	private Double lastLon;

	@Column
	private Instant lastPositionAt;

	protected Bicycle() {
		// exigido pelo JPA
	}

	/** Uma bicicleta nova começa sempre {@link BicycleStatus#DISPONIVEL}, num hub. */
	public Bicycle(String fleetId, Hub hub) {
		this.fleetId = fleetId;
		this.currentHub = hub;
		this.status = BicycleStatus.DISPONIVEL;
	}

	/**
	 * Elegível para reserva ou levantamento: disponível, num hub ativo, bateria conhecida e pelo menos igual ao
	 * mínimo, sem avaria. O mínimo é o configurado em {@link FleetProperties#minBatteryPercent()}.
	 */
	public boolean isEligibleForBooking(BigDecimal minBattery) {
		return status == BicycleStatus.DISPONIVEL
				&& pendingPickupKey == null
				&& currentHub != null
				&& currentHub.isActive()
				&& !faultBlocked
				&& batteryPercent != null
				&& batteryPercent.compareTo(minBattery) >= 0;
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
		// 5,009% ainda está acima do corte, embora a coluna guarde 5,00%.
		this.batteryAlert = BatteryAlert.classify(batteryPercent);
		this.batteryPercent = batteryPercent == null ? null : batteryPercent.setScale(2, RoundingMode.DOWN);
	}

	BatteryAlert batteryAlert() {
		// Compatibilidade com bicicletas registadas antes da coluna de alerta.
		return batteryAlert == null ? BatteryAlert.classify(batteryPercent) : batteryAlert;
	}

	public Instant getBatteryUpdatedAt() {
		return batteryUpdatedAt;
	}

	void setBatteryUpdatedAt(Instant batteryUpdatedAt) {
		this.batteryUpdatedAt = batteryUpdatedAt;
	}

	public boolean isFaultBlocked() {
		return faultBlocked;
	}

	String getReportedFault() {
		return reportedFault;
	}

	/** Guarda a avaria comunicada ({@code null}: nenhuma). Falso se já era conhecida ou se a notícia for antiga. */
	boolean registerFault(String code, Instant at) {
		if (java.util.Objects.equals(code, reportedFault)
				|| (reportedFaultAt != null && !at.isAfter(reportedFaultAt))) {
			return false;
		}
		this.reportedFault = code;
		this.reportedFaultAt = at;
		return true;
	}

	boolean hasPendingPickup() { return pendingPickupKey != null; }
	boolean heldForPickup(String requestKey) { return pendingPickupKey != null && pendingPickupKey.equals(requestKey); }

	void holdForPickup(String requestKey) {
		if (hasPendingPickup() || requestKey == null || requestKey.isBlank()) {
			throw new IllegalStateException("A bicicleta já tem um levantamento pendente ou a referência é inválida.");
		}
		pendingPickupKey = requestKey;
	}

	void releasePickup(String requestKey) {
		if (!java.util.Objects.equals(pendingPickupKey, requestKey) || pendingPickupKey == null) {
			throw new IllegalStateException("A referência não corresponde ao levantamento pendente.");
		}
		pendingPickupKey = null;
	}

	void setFaultBlocked(boolean faultBlocked) {
		this.faultBlocked = faultBlocked;
	}

	public LockState getLockState() {
		return lockState == null ? LockState.UNKNOWN : lockState;
	}

	void setLockState(LockState lockState) {
		this.lockState = lockState == null ? LockState.UNKNOWN : lockState;
	}

	public Double getLastLat() {
		return lastLat;
	}

	public Double getLastLon() {
		return lastLon;
	}

	public Instant getLastPositionAt() {
		return lastPositionAt;
	}

	void recordPosition(double lat, double lon, Instant at) {
		this.lastLat = lat;
		this.lastLon = lon;
		this.lastPositionAt = at;
	}

	void clearLastPosition() {
		this.lastLat = null;
		this.lastLon = null;
		this.lastPositionAt = null;
	}
}
