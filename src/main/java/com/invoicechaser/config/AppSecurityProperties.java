package com.invoicechaser.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Component
@ConfigurationProperties(prefix = "invoice.security")
public class AppSecurityProperties {
    private String settingsEncryptionKey;

    public String getSettingsEncryptionKey() {
        return settingsEncryptionKey;
    }

    public void setSettingsEncryptionKey(String settingsEncryptionKey) {
        this.settingsEncryptionKey = settingsEncryptionKey;
    }
}
