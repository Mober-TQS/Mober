package pt.ua.tqs.mober.fleet;

import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;

@Schema(description = "Resumo da devolução e da cobrança")
record RideReturnSummaryView(
        @Schema(description = "Identificador da viagem fechada") Long usageId,
        @Schema(description = "Distância percorrida em km") BigDecimal distanceKm,
        @Schema(description = "Preço por quilómetro aplicado, em euros") BigDecimal pricePerKm,
        @Schema(description = "Multa por atraso, em euros") BigDecimal lateFeeAmount,
        @Schema(description = "Taxa de reserva descontada no total, em euros") BigDecimal reservationFeeApplied,
        @Schema(description = "Custo total da viagem, em euros") BigDecimal totalCost,
        @Schema(description = "Valor cobrado pela viagem, em euros; 0 se não houve cobrança") BigDecimal chargedAmount,
        @Schema(description = "Taxa de reserva devolvida, em euros, quando excede o custo da viagem; 0 se não houve") BigDecimal refundedAmount,
        @Schema(description = "Estado da caução: RELEASED, CAPTURED ou NONE") String depositStatus,
        @Schema(description = "Resultado da cobrança: SUCCEEDED ou FAILED") String paymentStatus) {
}
