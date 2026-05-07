package com.invoicechaser.api;

public record NotificationSettingsDto(
        String fromEmail,
        String emailDeliveryMode,
        int reminderDaysBeforeDue,
        int reminderIntervalDays,
        boolean schedulerEnabled,
        boolean includeOverdueInvoices,
        String reminderSendTime,
        String reminderTimeZone,
        String paymentBaseUrl,
        String smtpHost,
        Integer smtpPort,
        String smtpUsername,
        boolean smtpPasswordConfigured,
        String extractionHints,
        String extractionLabelDueDate,
        String extractionLabelInvoiceNumber,
        String extractionLabelAmount,
        String emailTone
) {
}
