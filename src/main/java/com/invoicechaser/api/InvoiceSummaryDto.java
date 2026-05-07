package com.invoicechaser.api;

import com.invoicechaser.model.Invoice;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

public record InvoiceSummaryDto(
        Long id,
        String customerName,
        String invoiceNumber,
        String customerEmail,
        BigDecimal amount,
        LocalDate dueDate,
        LocalDate lastReminderSentOn,
        Invoice.Status status,
        String paymentLink,
        String paymentReference,
        LocalDateTime paidAt,
        LocalDateTime responseReceivedAt,
        String processingError,
        Long batchId
) {
    public static InvoiceSummaryDto fromEntity(Invoice invoice) {
        return new InvoiceSummaryDto(
                invoice.getId(),
                invoice.getCustomerName(),
                invoice.getInvoiceNumber(),
                invoice.getCustomerEmail(),
                invoice.getAmount(),
                invoice.getDueDate(),
                invoice.getLastReminderSentOn(),
                invoice.getStatus(),
                invoice.getPaymentLink(),
                invoice.getPaymentReference(),
                invoice.getPaidAt(),
                invoice.getResponseReceivedAt(),
                invoice.getProcessingError(),
                invoice.getBatchId()
        );
    }
}
