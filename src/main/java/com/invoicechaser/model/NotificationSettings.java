package com.invoicechaser.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.LocalDateTime;

@Entity
@Table(name = "notification_settings")
public class NotificationSettings {
    @Id
    private Long id = 1L;

    private String fromEmail;
    private String emailDeliveryMode;
    private Integer reminderDaysBeforeDue;
    private Integer reminderIntervalDays;
    private Boolean schedulerEnabled;
    private Boolean includeOverdueInvoices;
    private String reminderSendTime;
    private String reminderTimeZone;

    private String smtpHost;
    private Integer smtpPort;
    private String smtpUsername;
    private String paymentBaseUrl;

    @Column(length = 4096)
    private String smtpPasswordEncrypted;

    /** Optional organization-specific hints appended to the AI extraction prompt. */
    @Column(name = "extraction_hints", length = 4000)
    private String extractionHints;

    /** Document label(s) for payment due date (maps to dueDate). */
    @Column(name = "extraction_label_due_date", length = 500)
    private String extractionLabelDueDate;

    /** Document label(s) for invoice reference (maps to invoiceNumber). */
    @Column(name = "extraction_label_invoice_number", length = 500)
    private String extractionLabelInvoiceNumber;

    /** Document label(s) for total amount (maps to amount). */
    @Column(name = "extraction_label_amount", length = 500)
    private String extractionLabelAmount;

    @Column(name = "ai_message_tone", length = 32)
    private String aiMessageTone;

    private LocalDateTime updatedAt;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getFromEmail() {
        return fromEmail;
    }

    public void setFromEmail(String fromEmail) {
        this.fromEmail = fromEmail;
    }

    public String getEmailDeliveryMode() {
        return emailDeliveryMode;
    }

    public void setEmailDeliveryMode(String emailDeliveryMode) {
        this.emailDeliveryMode = emailDeliveryMode;
    }

    public Integer getReminderDaysBeforeDue() {
        return reminderDaysBeforeDue;
    }

    public void setReminderDaysBeforeDue(Integer reminderDaysBeforeDue) {
        this.reminderDaysBeforeDue = reminderDaysBeforeDue;
    }

    public Integer getReminderIntervalDays() {
        return reminderIntervalDays;
    }

    public void setReminderIntervalDays(Integer reminderIntervalDays) {
        this.reminderIntervalDays = reminderIntervalDays;
    }

    public Boolean getSchedulerEnabled() {
        return schedulerEnabled;
    }

    public void setSchedulerEnabled(Boolean schedulerEnabled) {
        this.schedulerEnabled = schedulerEnabled;
    }

    public Boolean getIncludeOverdueInvoices() {
        return includeOverdueInvoices;
    }

    public void setIncludeOverdueInvoices(Boolean includeOverdueInvoices) {
        this.includeOverdueInvoices = includeOverdueInvoices;
    }

    public String getReminderSendTime() {
        return reminderSendTime;
    }

    public void setReminderSendTime(String reminderSendTime) {
        this.reminderSendTime = reminderSendTime;
    }

    public String getReminderTimeZone() {
        return reminderTimeZone;
    }

    public void setReminderTimeZone(String reminderTimeZone) {
        this.reminderTimeZone = reminderTimeZone;
    }

    public String getSmtpHost() {
        return smtpHost;
    }

    public void setSmtpHost(String smtpHost) {
        this.smtpHost = smtpHost;
    }

    public Integer getSmtpPort() {
        return smtpPort;
    }

    public void setSmtpPort(Integer smtpPort) {
        this.smtpPort = smtpPort;
    }

    public String getSmtpUsername() {
        return smtpUsername;
    }

    public void setSmtpUsername(String smtpUsername) {
        this.smtpUsername = smtpUsername;
    }

    public String getPaymentBaseUrl() {
        return paymentBaseUrl;
    }

    public void setPaymentBaseUrl(String paymentBaseUrl) {
        this.paymentBaseUrl = paymentBaseUrl;
    }

    public String getSmtpPasswordEncrypted() {
        return smtpPasswordEncrypted;
    }

    public void setSmtpPasswordEncrypted(String smtpPasswordEncrypted) {
        this.smtpPasswordEncrypted = smtpPasswordEncrypted;
    }

    public String getExtractionHints() {
        return extractionHints;
    }

    public void setExtractionHints(String extractionHints) {
        this.extractionHints = extractionHints;
    }

    public String getExtractionLabelDueDate() {
        return extractionLabelDueDate;
    }

    public void setExtractionLabelDueDate(String extractionLabelDueDate) {
        this.extractionLabelDueDate = extractionLabelDueDate;
    }

    public String getExtractionLabelInvoiceNumber() {
        return extractionLabelInvoiceNumber;
    }

    public void setExtractionLabelInvoiceNumber(String extractionLabelInvoiceNumber) {
        this.extractionLabelInvoiceNumber = extractionLabelInvoiceNumber;
    }

    public String getExtractionLabelAmount() {
        return extractionLabelAmount;
    }

    public void setExtractionLabelAmount(String extractionLabelAmount) {
        this.extractionLabelAmount = extractionLabelAmount;
    }

    public String getAiMessageTone() {
        return aiMessageTone;
    }

    public void setAiMessageTone(String aiMessageTone) {
        this.aiMessageTone = aiMessageTone;
    }

    public LocalDateTime getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(LocalDateTime updatedAt) {
        this.updatedAt = updatedAt;
    }
}
