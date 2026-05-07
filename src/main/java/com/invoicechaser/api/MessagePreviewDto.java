package com.invoicechaser.api;

public record MessagePreviewDto(
        Long invoiceId,
        String messageType,
        String subject,
        String templateWithPlaceholders,
        String baseBody,
        String finalBody,
        String emailTone,
        String note
) {
}
