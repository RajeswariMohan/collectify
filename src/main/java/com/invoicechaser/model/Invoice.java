package com.invoicechaser.model;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

@Entity
@Table(name = "invoices")
public class Invoice {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String filePath;
    private String originalFileName;
    private String customerUid;
    private String customerName;
    private String invoiceNumber;
    private Long batchId;
    private String vendor;
    private BigDecimal amount;
    private LocalDate dueDate;
    private String customerEmail;
    private LocalDate lastReminderSentOn;
    private String paymentToken;
    private String paymentLink;
    private String paymentReference;
    private LocalDateTime paidAt;
    private LocalDateTime responseReceivedAt;
    @Column(length = 2000)
    private String processingError;

    @Enumerated(EnumType.STRING)
    private Status status;

    public enum Status {
        UPLOADED, PROCESSED, PENDING, PAID, OVERDUE, ERROR
    }

    // Getters and Setters
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public String getFilePath() { return filePath; }
    public void setFilePath(String filePath) { this.filePath = filePath; }

    public String getOriginalFileName() { return originalFileName; }
    public void setOriginalFileName(String originalFileName) { this.originalFileName = originalFileName; }

    public String getCustomerUid() { return customerUid; }
    public void setCustomerUid(String customerUid) { this.customerUid = customerUid; }

    public String getCustomerName() { return customerName; }
    public void setCustomerName(String customerName) { this.customerName = customerName; }

    public String getInvoiceNumber() { return invoiceNumber; }
    public void setInvoiceNumber(String invoiceNumber) { this.invoiceNumber = invoiceNumber; }

    public Long getBatchId() { return batchId; }
    public void setBatchId(Long batchId) { this.batchId = batchId; }

    public String getVendor() { return vendor; }
    public void setVendor(String vendor) { this.vendor = vendor; }

    public BigDecimal getAmount() { return amount; }
    public void setAmount(BigDecimal amount) { this.amount = amount; }

    public LocalDate getDueDate() { return dueDate; }
    public void setDueDate(LocalDate dueDate) { this.dueDate = dueDate; }

    public String getCustomerEmail() { return customerEmail; }
    public void setCustomerEmail(String customerEmail) { this.customerEmail = customerEmail; }

    public LocalDate getLastReminderSentOn() { return lastReminderSentOn; }
    public void setLastReminderSentOn(LocalDate lastReminderSentOn) { this.lastReminderSentOn = lastReminderSentOn; }

    public String getPaymentToken() { return paymentToken; }
    public void setPaymentToken(String paymentToken) { this.paymentToken = paymentToken; }

    public String getPaymentLink() { return paymentLink; }
    public void setPaymentLink(String paymentLink) { this.paymentLink = paymentLink; }

    public String getPaymentReference() { return paymentReference; }
    public void setPaymentReference(String paymentReference) { this.paymentReference = paymentReference; }

    public LocalDateTime getPaidAt() { return paidAt; }
    public void setPaidAt(LocalDateTime paidAt) { this.paidAt = paidAt; }

    public LocalDateTime getResponseReceivedAt() { return responseReceivedAt; }
    public void setResponseReceivedAt(LocalDateTime responseReceivedAt) { this.responseReceivedAt = responseReceivedAt; }

    public String getProcessingError() { return processingError; }
    public void setProcessingError(String processingError) { this.processingError = processingError; }

    public Status getStatus() { return status; }
    public void setStatus(Status status) { this.status = status; }
}
