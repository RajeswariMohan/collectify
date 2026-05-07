package com.invoicechaser.api;

import java.math.BigDecimal;

public record CashflowPointDto(
        String bucket,
        BigDecimal collectedAmount,
        BigDecimal projectedAmount,
        BigDecimal pendingAmount,
        long collectedInvoiceCount,
        long projectedInvoiceCount,
        long pendingInvoiceCount
) {
}
