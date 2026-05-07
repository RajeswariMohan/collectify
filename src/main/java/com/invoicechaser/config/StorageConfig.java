package com.invoicechaser.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Configuration
@ConfigurationProperties(prefix = "invoice.storage")
public class StorageConfig {

    private String path;

    public String getStoragePath() {
        return path;
    }

    public void setPath(String path) {
        this.path = path;
    }
}
