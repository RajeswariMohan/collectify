package com.invoicechaser.service;

import com.invoicechaser.ai.InvoiceExtractionResult;
import com.invoicechaser.ai.PaddleOcrInvoiceExtractor;
import com.invoicechaser.model.CustomerEmailMapping;
import com.invoicechaser.model.Invoice;
import java.util.Optional;

import com.invoicechaser.model.InvoiceBatch;
import com.invoicechaser.repository.InvoiceBatchRepository;
import com.invoicechaser.repository.InvoiceRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

@Service
public class InvoiceProcessingService {
    private static final Logger log = LoggerFactory.getLogger(InvoiceProcessingService.class);

    private final InvoiceRepository repository;
    private final InvoiceBatchRepository batchRepository;
    private final CustomerMappingService customerMappingService;
    private final PaddleOcrInvoiceExtractor invoiceExtractor;

    public InvoiceProcessingService(
            InvoiceRepository repository,
            InvoiceBatchRepository batchRepository,
            CustomerMappingService customerMappingService,
            PaddleOcrInvoiceExtractor invoiceExtractor
    ) {
        this.repository = repository;
        this.batchRepository = batchRepository;
        this.customerMappingService = customerMappingService;
        this.invoiceExtractor = invoiceExtractor;
    }

    @Async("invoiceTaskExecutor")
    public void processInvoiceAsync(Long invoiceId) {
        processInvoice(invoiceId);
    }

    public void processInvoice(Long invoiceId) {
        Invoice invoice = repository.findById(invoiceId).orElse(null);
        if (invoice == null) {
            log.warn("Invoice not found for async processing id={}", invoiceId);
            return;
        }

        try {
            InvoiceExtractionResult extraction = invoiceExtractor.extract(invoice.getFilePath());

            if (invoice.getCustomerName() == null || invoice.getCustomerName().isBlank()) {
                invoice.setCustomerName(extraction.customerName());
            }
            invoice.setInvoiceNumber(extraction.invoiceNumber());
            invoice.setVendor(extraction.vendor());
            invoice.setAmount(extraction.amount());
            invoice.setDueDate(extraction.dueDate());
            resolveCustomer(invoice).ifPresent(customer -> {
                invoice.setCustomerUid(customer.getCustomerUid());
                invoice.setCustomerName(customer.getCustomerName());
                if (invoice.getCustomerEmail() == null || invoice.getCustomerEmail().isBlank()) {
                    invoice.setCustomerEmail(customer.getEmail());
                }
            });
            if (extraction.requiresManualReview()) {
                invoice.setProcessingError(extraction.reviewReason());
                invoice.setStatus(Invoice.Status.ERROR);
            } else {
                invoice.setProcessingError(null);
                invoice.setStatus(Invoice.Status.PROCESSED);
            }
        } catch (Exception e) {
            log.error("Invoice OCR processing failed for invoice id={} path={}", invoice.getId(), invoice.getFilePath(), e);
            invoice.setProcessingError(summarizeException(e));
            invoice.setStatus(Invoice.Status.ERROR);
        }

        repository.save(invoice);
        updateBatchProgress(invoice);
    }

    private String summarizeException(Exception e) {
        String message = e.getMessage();
        if (message == null || message.isBlank()) {
            message = e.getClass().getSimpleName();
        }
        return message.length() > 1800 ? message.substring(0, 1800) : message;
    }

    private Optional<CustomerEmailMapping> resolveCustomer(Invoice invoice) {
        if (invoice.getCustomerUid() != null && !invoice.getCustomerUid().isBlank()) {
            Optional<CustomerEmailMapping> byUid = customerMappingService.resolveCustomerByUid(invoice.getCustomerUid());
            if (byUid.isPresent()) {
                return byUid;
            }
        }
        if (invoice.getCustomerEmail() != null && !invoice.getCustomerEmail().isBlank()) {
            Optional<CustomerEmailMapping> byEmail = customerMappingService.resolveCustomerByEmail(invoice.getCustomerEmail());
            if (byEmail.isPresent()) {
                return byEmail;
            }
        }
        return customerMappingService.resolveUniqueCustomerByName(invoice.getCustomerName());
    }

    private void updateBatchProgress(Invoice invoice) {
        if (invoice.getBatchId() == null) {
            return;
        }
        InvoiceBatch batch = batchRepository.findById(invoice.getBatchId()).orElse(null);
        if (batch == null) {
            return;
        }
        batch.setProcessedFiles(batch.getProcessedFiles() + 1);
        if (invoice.getStatus() == Invoice.Status.PROCESSED) {
            batch.setSuccessFiles(batch.getSuccessFiles() + 1);
        } else {
            batch.setFailedFiles(batch.getFailedFiles() + 1);
        }
        if (batch.getProcessedFiles() >= batch.getTotalFiles()) {
            batch.setCompletedAt(java.time.LocalDateTime.now());
            if (batch.getFailedFiles() == 0) {
                batch.setStatus(InvoiceBatch.Status.COMPLETED);
            } else if (batch.getSuccessFiles() == 0) {
                batch.setStatus(InvoiceBatch.Status.FAILED);
            } else {
                batch.setStatus(InvoiceBatch.Status.PARTIAL_FAILED);
            }
        }
        batchRepository.save(batch);
    }
}
