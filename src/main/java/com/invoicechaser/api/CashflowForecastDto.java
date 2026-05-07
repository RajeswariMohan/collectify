package com.invoicechaser.api;

import java.math.BigDecimal;
import java.util.List;

public record CashflowForecastDto(
        String period,
        String fromDate,
        String toDate,
        BigDecimal collectedAmount,
        BigDecimal projectedAmount,
        BigDecimal pendingAmount,
        long collectedInvoiceCount,
        long projectedInvoiceCount,
        long pendingInvoiceCount,
        List<CashflowPointDto> points
) {
}
