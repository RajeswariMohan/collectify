package com.invoicechaser.api;

public record UpdateNotificationSettingsRequest(
        String fromEmail,
        String emailDeliveryMode,
        Integer reminderDaysBeforeDue,
        Integer reminderIntervalDays,
        Boolean schedulerEnabled,
        Boolean includeOverdueInvoices,
        String reminderSendTime,
        String reminderTimeZone,
        String paymentBaseUrl,
        String smtpHost,
        Integer smtpPort,
        String smtpUsername,
        String smtpPassword,
        Boolean clearSmtpPassword,
        String extractionHints,
        String extractionLabelDueDate,
        String extractionLabelInvoiceNumber,
        String extractionLabelAmount,
        String emailTone
) {
}
