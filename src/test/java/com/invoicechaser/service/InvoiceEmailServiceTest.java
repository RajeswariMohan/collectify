package com.invoicechaser.service;

import com.invoicechaser.api.MessagePreviewDto;
import com.invoicechaser.model.Invoice;
import com.invoicechaser.repository.InvoiceRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class InvoiceEmailServiceTest {
    @Mock
    private NotificationSettingsService notificationSettingsService;
    @Mock
    private InvoiceRepository repository;
    @Mock
    private PaymentLinkService paymentLinkService;
    @Mock
    private CustomerMappingService customerMappingService;

    private InvoiceEmailService service;

    @BeforeEach
    void setUp() {
        service = new InvoiceEmailService(notificationSettingsService, repository, paymentLinkService, customerMappingService);
    }

    @Test
    void previewInvoiceMessageUsesProfessionalTemplate() {
        when(repository.findById(15L)).thenReturn(Optional.of(invoice()));
        when(notificationSettingsService.getEffectiveSettings()).thenReturn(settings("PROFESSIONAL"));

        MessagePreviewDto preview = service.previewMessage(15L, "INVOICE");

        assertThat(preview.invoiceId()).isEqualTo(15L);
        assertThat(preview.messageType()).isEqualTo("INVOICE");
        assertThat(preview.subject()).isEqualTo("Invoice 15 - Action Required by 2026-05-10");
        assertThat(preview.finalBody())
                .contains("Please find the attached invoice for Invoice ID: 15")
                .contains("Pay now: https://pay.example/inv-15")
                .contains("Best regards,\nRajeswari Mohan");
        assertThat(preview.note()).isEqualTo("Template generated using professional tone.");
    }

    @Test
    void previewReminderMessageSupportsFriendlyTone() {
        when(repository.findById(15L)).thenReturn(Optional.of(invoice()));
        when(notificationSettingsService.getEffectiveSettings()).thenReturn(settings("FRIENDLY"));

        MessagePreviewDto preview = service.previewMessage(15L, "REMINDER");

        assertThat(preview.messageType()).isEqualTo("REMINDER");
        assertThat(preview.subject()).isEqualTo("Friendly Reminder: Invoice 15 Due 2026-05-10");
        assertThat(preview.finalBody())
                .contains("This is a friendly reminder that invoice 15 is due on 2026-05-10.")
                .contains("Warm regards,\nRajeswari Mohan");
    }

    @Test
    void previewMessageRejectsUnsupportedType() {
        when(repository.findById(15L)).thenReturn(Optional.of(invoice()));
        when(notificationSettingsService.getEffectiveSettings()).thenReturn(settings("PROFESSIONAL"));

        assertThatThrownBy(() -> service.previewMessage(15L, "THANK_YOU"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Unsupported preview type. Allowed: INVOICE, REMINDER.");
    }

    private Invoice invoice() {
        Invoice invoice = new Invoice();
        invoice.setId(15L);
        invoice.setDueDate(LocalDate.of(2026, 5, 10));
        invoice.setPaymentLink("https://pay.example/inv-15");
        return invoice;
    }

    private NotificationSettingsService.EffectiveNotificationSettings settings(String tone) {
        return new NotificationSettingsService.EffectiveNotificationSettings(
                "Rajeswari Mohan",
                "SMTP",
                3,
                2,
                true,
                true,
                "09:00",
                "Asia/Kolkata",
                null,
                "smtp.gmail.com",
                587,
                "appcollectify@gmail.com",
                "secret",
                tone
        );
    }
}
