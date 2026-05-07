package com.invoicechaser.api;

import com.invoicechaser.model.InvoiceBatch;

import java.time.LocalDateTime;

public record BatchSummaryDto(
        Long id,
        String originalZipName,
        int totalFiles,
        int processedFiles,
        int successFiles,
        int failedFiles,
        int importedMappings,
        InvoiceBatch.Status status,
        String errorMessage,
        LocalDateTime createdAt,
        LocalDateTime completedAt
) {
    public static BatchSummaryDto fromEntity(InvoiceBatch batch) {
        return new BatchSummaryDto(
                batch.getId(),
                batch.getOriginalZipName(),
                batch.getTotalFiles(),
                batch.getProcessedFiles(),
                batch.getSuccessFiles(),
                batch.getFailedFiles(),
                batch.getImportedMappings(),
                batch.getStatus(),
                batch.getErrorMessage(),
                batch.getCreatedAt(),
                batch.getCompletedAt()
        );
    }
}
