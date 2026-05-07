package com.invoicechaser.model;

import jakarta.persistence.*;

import java.time.LocalDateTime;

@Entity
@Table(name = "invoice_batches")
public class InvoiceBatch {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String originalZipName;
    private int totalFiles;
    private int processedFiles;
    private int successFiles;
    private int failedFiles;
    private int importedMappings;
    @Column(length = 2000)
    private String errorMessage;
    private LocalDateTime createdAt;
    private LocalDateTime completedAt;

    @Enumerated(EnumType.STRING)
    private Status status;

    public enum Status {
        RECEIVED, PROCESSING, COMPLETED, PARTIAL_FAILED, FAILED
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public String getOriginalZipName() { return originalZipName; }
    public void setOriginalZipName(String originalZipName) { this.originalZipName = originalZipName; }

    public int getTotalFiles() { return totalFiles; }
    public void setTotalFiles(int totalFiles) { this.totalFiles = totalFiles; }

    public int getProcessedFiles() { return processedFiles; }
    public void setProcessedFiles(int processedFiles) { this.processedFiles = processedFiles; }

    public int getSuccessFiles() { return successFiles; }
    public void setSuccessFiles(int successFiles) { this.successFiles = successFiles; }

    public int getFailedFiles() { return failedFiles; }
    public void setFailedFiles(int failedFiles) { this.failedFiles = failedFiles; }

    public int getImportedMappings() { return importedMappings; }
    public void setImportedMappings(int importedMappings) { this.importedMappings = importedMappings; }

    public String getErrorMessage() { return errorMessage; }
    public void setErrorMessage(String errorMessage) { this.errorMessage = errorMessage; }

    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }

    public LocalDateTime getCompletedAt() { return completedAt; }
    public void setCompletedAt(LocalDateTime completedAt) { this.completedAt = completedAt; }

    public Status getStatus() { return status; }
    public void setStatus(Status status) { this.status = status; }
}
