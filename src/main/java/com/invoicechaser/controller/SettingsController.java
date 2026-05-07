package com.invoicechaser.controller;

import com.invoicechaser.api.NotificationSettingsDto;
import com.invoicechaser.api.UpdateNotificationSettingsRequest;
import com.invoicechaser.service.NotificationSettingsService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/settings")
public class SettingsController {
    private final NotificationSettingsService notificationSettingsService;

    public SettingsController(NotificationSettingsService notificationSettingsService) {
        this.notificationSettingsService = notificationSettingsService;
    }

    @GetMapping("/notifications")
    public ResponseEntity<NotificationSettingsDto> getNotificationSettings() {
        return ResponseEntity.ok(notificationSettingsService.getSettings());
    }

    @PutMapping("/notifications")
    public ResponseEntity<NotificationSettingsDto> updateNotificationSettings(
            @RequestBody UpdateNotificationSettingsRequest request
    ) {
        return ResponseEntity.ok(notificationSettingsService.updateSettings(request));
    }
}
