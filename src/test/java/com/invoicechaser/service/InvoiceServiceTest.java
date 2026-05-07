package com.invoicechaser.service;

import com.invoicechaser.api.UpdateInvoiceRequest;
import com.invoicechaser.config.StorageConfig;
import com.invoicechaser.model.Invoice;
import com.invoicechaser.repository.InboundEmailResponseRepository;
import com.invoicechaser.repository.InvoiceBatchRepository;
import com.invoicechaser.repository.InvoiceRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class InvoiceServiceTest {
    @Mock
    private StorageConfig storageConfig;
    @Mock
    private InvoiceRepository repository;
    @Mock
    private InvoiceBatchRepository batchRepository;
    @Mock
    private InvoiceProcessingService processingService;
    @Mock
    private InvoiceEmailService invoiceEmailService;
    @Mock
    private BatchUploadService batchUploadService;
    @Mock
    private CustomerMappingService customerMappingService;
    @Mock
    private PaymentLinkService paymentLinkService;
    @Mock
    private InboundEmailResponseRepository inboundEmailResponseRepository;

    private InvoiceService service;

    @BeforeEach
    void setUp() {
        service = new InvoiceService(
                storageConfig,
                repository,
                batchRepository,
                processingService,
                invoiceEmailService,
                batchUploadService,
                customerMappingService,
                paymentLinkService,
                inboundEmailResponseRepository
        );
    }

    @Test
    void sendInvoiceEmailDelegatesForValidAddress() {
        Map<String, Object> result = service.sendInvoiceEmail(10L, "client@example.com");

        assertThat(result)
                .containsEntry("invoiceId", 10L)
                .containsEntry("status", "SENT")
                .containsEntry("message", "Invoice email sent successfully.");
        verify(invoiceEmailService).sendInvoiceToCustomer(10L, "client@example.com");
    }

    @Test
    void sendInvoiceEmailRejectsInvalidAddress() {
        assertThatThrownBy(() -> service.sendInvoiceEmail(10L, "not-an-email"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Invalid email format.");

        verify(invoiceEmailService, never()).sendInvoiceToCustomer(any(), any());
    }

    @Test
    void markInvoicePaidSetsPaidStatusAndReference() {
        Invoice invoice = invoice(10L);
        invoice.setStatus(Invoice.Status.PROCESSED);
        when(repository.findById(10L)).thenReturn(Optional.of(invoice));
        when(repository.save(any(Invoice.class))).thenAnswer(invocation -> invocation.getArgument(0));

        Invoice result = service.markInvoicePaid(10L, "  REF-123  ");

        assertThat(result.getStatus()).isEqualTo(Invoice.Status.PAID);
        assertThat(result.getPaymentReference()).isEqualTo("REF-123");
        assertThat(result.getPaidAt()).isNotNull();
        assertThat(result.getProcessingError()).isNull();
    }

    @Test
    void markInvoiceResponseReceivedStopsFutureReminders() {
        Invoice invoice = invoice(10L);
        when(repository.findById(10L)).thenReturn(Optional.of(invoice));
        when(repository.save(any(Invoice.class))).thenAnswer(invocation -> invocation.getArgument(0));

        Invoice result = service.markInvoiceResponseReceived(10L);

        assertThat(result.getResponseReceivedAt()).isNotNull();
    }

    @Test
    void updateInvoiceClearsManualReviewWhenRequiredFieldsAreFixed() {
        Invoice invoice = invoice(10L);
        invoice.setStatus(Invoice.Status.ERROR);
        invoice.setProcessingError("Manual review required: amount missing");
        when(repository.findById(10L)).thenReturn(Optional.of(invoice));
        when(repository.save(any(Invoice.class))).thenAnswer(invocation -> invocation.getArgument(0));

        Invoice result = service.updateInvoice(
                10L,
                new UpdateInvoiceRequest("Acme Ltd", "client@example.com", "INV-001", new BigDecimal("500.00"), "2026-05-10")
        );

        assertThat(result.getStatus()).isEqualTo(Invoice.Status.PROCESSED);
        assertThat(result.getProcessingError()).isNull();
        assertThat(result.getCustomerName()).isEqualTo("Acme Ltd");
        assertThat(result.getCustomerEmail()).isEqualTo("client@example.com");
        assertThat(result.getInvoiceNumber()).isEqualTo("INV-001");
        assertThat(result.getAmount()).isEqualByComparingTo("500.00");
        assertThat(result.getDueDate()).isEqualTo(LocalDate.of(2026, 5, 10));
    }

    @Test
    void updateInvoiceRejectsNegativeAmount() {
        when(repository.findById(10L)).thenReturn(Optional.of(invoice(10L)));

        assertThatThrownBy(() -> service.updateInvoice(
                10L,
                new UpdateInvoiceRequest(null, null, null, new BigDecimal("-1.00"), null)
        ))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("amount must be >= 0.");

        verify(repository, never()).save(any());
    }

    @Test
    void updateInvoiceRejectsBadDueDate() {
        when(repository.findById(10L)).thenReturn(Optional.of(invoice(10L)));

        assertThatThrownBy(() -> service.updateInvoice(
                10L,
                new UpdateInvoiceRequest(null, null, null, null, "05/10/2026")
        ))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("dueDate must be in yyyy-MM-dd format.");

        verify(repository, never()).save(any());
    }

    @Test
    void getCashflowForecastRejectsInvalidDateWindow() {
        assertThatThrownBy(() -> service.getCashflowForecast("MONTH", "2026-05-31", "2026-04-01"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("fromDate must be before or equal to toDate.");

        verify(repository, never()).findAll();
    }

    private Invoice invoice(Long id) {
        Invoice invoice = new Invoice();
        invoice.setId(id);
        invoice.setStatus(Invoice.Status.PROCESSED);
        return invoice;
    }
}
