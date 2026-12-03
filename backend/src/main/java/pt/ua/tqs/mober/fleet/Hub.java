package pt.ua.tqs.mober.fleet;

import java.math.BigDecimal;
import java.util.Locale;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Posto fixo de levantamento, devolução e carregamento. */
@Entity
@Table(name = "hub")
public class Hub {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	/** Identificador de negócio escolhido pelo administrador; é o que o simulador envia em {@code hubId}. */
	@Column(nullable = false, unique = true, length = 64)
	private String identifier;

	@Column(nullable = false, length = 100)
	private String name;

	/** Nome em minúsculas: a restrição unique garante nomes únicos mesmo com pedidos simultâneos. */
	@Column(nullable = false, unique = true, length = 100)
	private String nameKey;

	@Column(nullable = false, precision = 10, scale = 7)
	private BigDecimal latitude;

	@Column(nullable = false, precision = 10, scale = 7)
	private BigDecimal longitude;

	@Column(nullable = false)
	private int capacity;

	@Column(nullable = false)
	private boolean active = true;

	protected Hub() {
		// exigido pelo JPA
	}

	public Hub(String identifier, String name, BigDecimal latitude, BigDecimal longitude, int capacity) {
		this.identifier = identifier;
		this.name = name;
		this.nameKey = nameKey(name);
		this.latitude = latitude;
		this.longitude = longitude;
		this.capacity = capacity;
	}

	static String nameKey(String name) {
		return name.strip().toLowerCase(Locale.ROOT);
	}

	public Long getId() {
		return id;
	}

	public String getIdentifier() {
		return identifier;
	}

	public String getName() {
		return name;
	}

	public BigDecimal getLatitude() {
		return latitude;
	}

	public BigDecimal getLongitude() {
		return longitude;
	}

	public int getCapacity() {
		return capacity;
	}

	public boolean isActive() {
		return active;
	}

	/** Um hub inativo não recebe bicicletas e as que lá estão deixam de ser elegíveis. */
	void deactivate() {
		this.active = false;
	}
}
