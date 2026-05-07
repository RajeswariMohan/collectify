package com.invoicechaser.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.concurrent.atomic.AtomicReference;

@Service
public class ReminderSchedulerService {
    private static final Logger log = LoggerFactory.getLogger(ReminderSchedulerService.class);
    private final AtomicReference<String> lastRunKey = new AtomicReference<>("");

    private final NotificationSettingsService notificationSettingsService;
    private final InvoiceEmailService invoiceEmailService;

    public ReminderSchedulerService(
            NotificationSettingsService notificationSettingsService,
            InvoiceEmailService invoiceEmailService
    ) {
        this.notificationSettingsService = notificationSettingsService;
        this.invoiceEmailService = invoiceEmailService;
    }

    @Scheduled(fixedDelayString = "${invoice.notifications.scheduler-check-interval-ms:30000}")
    public void sendScheduledReminders() {
        NotificationSettingsService.EffectiveNotificationSettings settings = notificationSettingsService.getEffectiveSettings();
        if (!settings.schedulerEnabled()) {
            return;
        }
        ZoneId zone = ZoneId.of(settings.reminderTimeZone());
        ZonedDateTime now = ZonedDateTime.now(zone);
        LocalTime configuredTime = LocalTime.parse(settings.reminderSendTime());
        if (now.toLocalTime().isBefore(configuredTime)) {
            return;
        }
        String runKey = zone.getId() + "|" + now.toLocalDate();
        if (runKey.equals(lastRunKey.get())) {
            return;
        }
        lastRunKey.set(runKey);
        int count = invoiceEmailService.sendDueReminders();
        if (count > 0) {
            log.info("Reminder scheduler sent {} email(s) at configured time {} {}.", count, settings.reminderSendTime(), zone.getId());
        }
    }
}
