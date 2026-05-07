package com.invoicechaser.service;

import com.invoicechaser.ai.AiCustomerResponseClassifierService;
import com.invoicechaser.model.InboundEmailResponse;
import com.invoicechaser.repository.CustomerEmailMappingRepository;
import com.invoicechaser.repository.InboundEmailResponseRepository;
import com.invoicechaser.repository.InvoiceRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.any;

@ExtendWith(MockitoExtension.class)
class InboundEmailResponseServiceTest {
    @Mock
    private InboundEmailResponseRepository inboundRepository;
    @Mock
    private InvoiceRepository invoiceRepository;
    @Mock
    private CustomerEmailMappingRepository customerEmailMappingRepository;
    @Mock
    private NotificationSettingsService notificationSettingsService;
    @Mock
    private InvoiceEmailService invoiceEmailService;
    @Mock
    private AiCustomerResponseClassifierService aiCustomerResponseClassifierService;

    private InboundEmailResponseService service;

    @BeforeEach
    void setUp() {
        service = new InboundEmailResponseService(
                inboundRepository,
                invoiceRepository,
                customerEmailMappingRepository,
                notificationSettingsService,
                invoiceEmailService,
                aiCustomerResponseClassifierService
        );
    }

    @Test
    void syncInboxReturnsClearMessageWhenNoCustomersAreConfigured() {
        when(notificationSettingsService.getEffectiveSettings()).thenReturn(settings("appcollectify@gmail.com", "secret"));
        when(customerEmailMappingRepository.findAll()).thenReturn(List.of());

        Map<String, Object> result = service.syncInbox("2026-04-01", "2026-04-30");

        assertThat(result)
                .containsEntry("status", "COMPLETED")
                .containsEntry("imported", 0)
                .containsEntry("skippedNonCustomer", 0)
                .containsEntry("message", "No customer email addresses are configured in Customer Directory.");
    }

    @Test
    void syncInboxRejectsMissingEmailCredentials() {
        when(notificationSettingsService.getEffectiveSettings()).thenReturn(settings("", ""));

        assertThatThrownBy(() -> service.syncInbox("2026-04-01", "2026-04-30"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Email account and password are required to sync customer replies.");

        verify(customerEmailMappingRepository, never()).findAll();
    }

    @Test
    void syncInboxRejectsFromDateAfterToDate() {
        when(notificationSettingsService.getEffectiveSettings()).thenReturn(settings("appcollectify@gmail.com", "secret"));

        assertThatThrownBy(() -> service.syncInbox("2026-05-31", "2026-04-01"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("From date must be before or equal to To date.");

        verify(customerEmailMappingRepository, never()).findAll();
    }

    @Test
    void syncInboxRejectsDateRangeLongerThanThirtyOneDays() {
        when(notificationSettingsService.getEffectiveSettings()).thenReturn(settings("appcollectify@gmail.com", "secret"));

        assertThatThrownBy(() -> service.syncInbox("2026-04-01", "2026-05-10"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Customer response date range cannot exceed 31 days.");

        verify(customerEmailMappingRepository, never()).findAll();
    }

    @Test
    void replyToResponseRejectsEmptyBody() {
        assertThatThrownBy(() -> service.replyToResponse(25L, "   "))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Reply body is required.");

        verify(inboundRepository, never()).findById(25L);
    }

    @Test
    void replyToResponseSendsThreadedReplyHeaders() {
        InboundEmailResponse response = new InboundEmailResponse();
        response.setId(25L);
        response.setFromEmail("customer@example.com");
        response.setSubject("Invoice 15 - Due 2026-05-10");
        response.setMessageId("<customer-message@example.com>");
        response.setReferencesHeader("<original-message@example.com>");
        when(inboundRepository.findById(25L)).thenReturn(Optional.of(response));
        when(inboundRepository.save(any(InboundEmailResponse.class))).thenAnswer(invocation -> invocation.getArgument(0));

        service.replyToResponse(25L, "Thanks, we will check this.");

        verify(invoiceEmailService).sendCustomReplyEmail(
                "customer@example.com",
                "Re: Invoice 15 - Due 2026-05-10",
                "Thanks, we will check this.",
                "<customer-message@example.com>",
                "<original-message@example.com> <customer-message@example.com>"
        );
        assertThat(response.getStatus()).isEqualTo("REPLIED");
        assertThat(response.getRepliedAt()).isNotNull();
    }

    @Test
    void detectPaymentEvidenceFindsPaymentReferenceDetails() {
        InboundEmailResponseService.PaymentEvidence result = service.detectPaymentEvidence(
                "Re: Invoice 42",
                "Payment completed. UTR: AXIS123456789. Please update your records.",
                List.of()
        );

        assertThat(result.detected()).isTrue();
        assertThat(result.reference()).isEqualTo("AXIS123456789");
    }

    @Test
    void detectPaymentEvidenceFindsPaymentScreenshotAttachment() {
        InboundEmailResponseService.PaymentEvidence result = service.detectPaymentEvidence(
                "Invoice 42 payment",
                "Please find attached.",
                List.of("payment-screenshot.png")
        );

        assertThat(result.detected()).isTrue();
    }

    @Test
    void detectPaymentEvidenceDoesNotTreatFuturePromiseAsPaid() {
        InboundEmailResponseService.PaymentEvidence result = service.detectPaymentEvidence(
                "Re: Invoice 42",
                "We will make the payment by Friday.",
                List.of()
        );

        assertThat(result.detected()).isFalse();
    }

    private NotificationSettingsService.EffectiveNotificationSettings settings(String smtpUsername, String smtpPassword) {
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
                smtpUsername,
                smtpPassword,
                "PROFESSIONAL"
        );
    }
}
