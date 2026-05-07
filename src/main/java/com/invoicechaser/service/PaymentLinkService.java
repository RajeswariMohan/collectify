package com.invoicechaser.service;

import com.invoicechaser.model.Invoice;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.UUID;

@Service
public class PaymentLinkService {

    private final NotificationSettingsService notificationSettingsService;

    public PaymentLinkService(NotificationSettingsService notificationSettingsService) {
        this.notificationSettingsService = notificationSettingsService;
    }

    public void ensurePaymentLink(Invoice invoice) {
        if (invoice.getId() == null) {
            throw new IllegalArgumentException("Invoice must be persisted before generating payment link.");
        }
        if (invoice.getPaymentToken() == null || invoice.getPaymentToken().isBlank()) {
            invoice.setPaymentToken(UUID.randomUUID().toString().replace("-", ""));
        }
        String baseUrl = normalizeBaseUrl(notificationSettingsService.getEffectiveSettings().paymentBaseUrl());
        if (!StringUtils.hasText(baseUrl)) {
            return;
        }
        if (invoice.getPaymentLink() == null || invoice.getPaymentLink().isBlank()) {
            invoice.setPaymentLink(buildPaymentLink(baseUrl, invoice.getId(), invoice.getPaymentToken()));
        }
    }

    private String buildPaymentLink(String baseUrl, Long invoiceId, String token) {
        return baseUrl + "/payments/pay?invoiceId=" + invoiceId + "&token=" + token;
    }

    private String normalizeBaseUrl(String baseUrl) {
        if (baseUrl == null || baseUrl.isBlank()) {
            return "";
        }
        return baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
    }
}
