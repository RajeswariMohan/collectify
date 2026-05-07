package com.invoicechaser.api;

import com.invoicechaser.model.InboundEmailResponse;

import java.time.LocalDateTime;

public record InboundEmailResponseDto(
        Long id,
        Long invoiceId,
        String customerName,
        String fromEmail,
        String subject,
        String bodyPreview,
        String responseType,
        String status,
        LocalDateTime receivedAt,
        LocalDateTime repliedAt
) {
    public static InboundEmailResponseDto fromEntity(InboundEmailResponse entity) {
        return new InboundEmailResponseDto(
                entity.getId(),
                entity.getInvoiceId(),
                entity.getCustomerName(),
                entity.getFromEmail(),
                entity.getSubject(),
                entity.getBodyPreview(),
                entity.getResponseType(),
                entity.getStatus(),
                entity.getReceivedAt(),
                entity.getRepliedAt()
        );
    }
}
