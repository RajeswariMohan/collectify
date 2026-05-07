package com.invoicechaser.api;

import java.math.BigDecimal;

public record UpdateInvoiceRequest(
        String customerName,
        String customerEmail,
        String invoiceNumber,
        BigDecimal amount,
        String dueDate
) {
}
