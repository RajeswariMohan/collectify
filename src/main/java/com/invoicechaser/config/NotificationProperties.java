package com.invoicechaser.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Component
@ConfigurationProperties(prefix = "invoice.notifications")
public class NotificationProperties {

    private String fromEmail;
    private int reminderDaysBeforeDue = 3;
    private int reminderIntervalDays = 1;
    private boolean schedulerEnabled = true;
    private boolean includeOverdueInvoices = true;
    private String reminderSendTime = "09:00";
    private String reminderTimeZone = "";
    private String paymentBaseUrl = "";
    private String emailDeliveryMode = "AUTO";

    public String getFromEmail() {
        return fromEmail;
    }

    public void setFromEmail(String fromEmail) {
        this.fromEmail = fromEmail;
    }

    public int getReminderDaysBeforeDue() {
        return reminderDaysBeforeDue;
    }

    public void setReminderDaysBeforeDue(int reminderDaysBeforeDue) {
        this.reminderDaysBeforeDue = reminderDaysBeforeDue;
    }

    public int getReminderIntervalDays() {
        return reminderIntervalDays;
    }

    public void setReminderIntervalDays(int reminderIntervalDays) {
        this.reminderIntervalDays = reminderIntervalDays;
    }

    public boolean isSchedulerEnabled() {
        return schedulerEnabled;
    }

    public void setSchedulerEnabled(boolean schedulerEnabled) {
        this.schedulerEnabled = schedulerEnabled;
    }

    public boolean isIncludeOverdueInvoices() {
        return includeOverdueInvoices;
    }

    public void setIncludeOverdueInvoices(boolean includeOverdueInvoices) {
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

    public String getPaymentBaseUrl() {
        return paymentBaseUrl;
    }

    public void setPaymentBaseUrl(String paymentBaseUrl) {
        this.paymentBaseUrl = paymentBaseUrl;
    }

    public String getEmailDeliveryMode() {
        return emailDeliveryMode;
    }

    public void setEmailDeliveryMode(String emailDeliveryMode) {
        this.emailDeliveryMode = emailDeliveryMode;
    }
}
