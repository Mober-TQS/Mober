package pt.ua.tqs.mober.fleet;

import java.math.BigDecimal;

record RideReturnSummaryView(
        Long usageId,
        BigDecimal distanceKm,
        BigDecimal pricePerKm,
        BigDecimal lateFeeAmount,
        BigDecimal reservationFeeApplied,
        BigDecimal totalCost,
        BigDecimal chargedAmount,
        BigDecimal refundedAmount,
        String depositStatus,
        String paymentStatus) {
}
