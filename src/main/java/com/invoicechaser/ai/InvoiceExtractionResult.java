package com.invoicechaser.ai;

import java.math.BigDecimal;
import java.time.LocalDate;

public record InvoiceExtractionResult(
        String customerName,
        String invoiceNumber,
        String vendor,
        BigDecimal amount,
        LocalDate dueDate,
        double confidence,
        String reviewReason
) {
    public boolean requiresManualReview() {
        return reviewReason != null && !reviewReason.isBlank();
    }
}
