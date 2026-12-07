package pt.ua.tqs.mober.fleet;

import java.math.BigDecimal;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;

/**
 * Regras configuráveis da frota ({@code mober.fleet.*}).
 *
 * @param minBatteryPercent bateria mínima (%) para uma bicicleta ser reservada ou levantada (BR-INV-08);
 *                          75 % é o valor inicial do Modelo.md
 */
@Validated
@ConfigurationProperties("mober.fleet")
public record FleetProperties(
		@NotNull @DecimalMin("0") @DecimalMax("100") @DefaultValue("75") BigDecimal minBatteryPercent) {
}
