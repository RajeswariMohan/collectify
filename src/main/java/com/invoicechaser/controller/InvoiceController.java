package com.invoicechaser.controller;

import com.invoicechaser.api.InvoiceSummaryDto;
import com.invoicechaser.api.MessagePreviewDto;
import com.invoicechaser.api.PageResponse;
import com.invoicechaser.api.CashflowForecastDto;
import com.invoicechaser.api.UpdateInvoiceRequest;
import com.invoicechaser.model.Invoice;
import com.invoicechaser.model.InvoiceBatch;
import com.invoicechaser.service.InvoiceService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.Map;

@RestController
@RequestMapping("/invoices")
public class InvoiceController {

    private final InvoiceService service;

    public InvoiceController(InvoiceService service) {
        this.service = service;
    }

    @PostMapping(value = "/upload", consumes = "multipart/form-data")
    public ResponseEntity<Invoice> upload(
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "customerEmail", required = false) String customerEmail
    ) throws Exception {
        return ResponseEntity.ok(service.uploadInvoice(file, customerEmail));
    }

    @GetMapping("/{id}")
    public ResponseEntity<Invoice> get(@PathVariable Long id) {
        return ResponseEntity.ok(service.getInvoice(id));
    }

    @PutMapping("/{id}")
    public ResponseEntity<Invoice> updateInvoice(
            @PathVariable Long id,
            @RequestBody UpdateInvoiceRequest request
    ) {
        return ResponseEntity.ok(service.updateInvoice(id, request));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> deleteInvoice(@PathVariable Long id) {
        service.deleteInvoice(id);
        return ResponseEntity.noContent().build();
    }

    @GetMapping
    public ResponseEntity<PageResponse<InvoiceSummaryDto>> listInvoices(
            @RequestParam(value = "page", defaultValue = "0") int page,
            @RequestParam(value = "size", defaultValue = "20") int size,
            @RequestParam(value = "sortBy", required = false) String sortBy,
            @RequestParam(value = "sortDir", required = false) String sortDir,
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "customer", required = false) String customer,
            @RequestParam(value = "invoiceNumber", required = false) String invoiceNumber,
            @RequestParam(value = "batchId", required = false) Long batchId
    ) {
        return ResponseEntity.ok(service.listInvoices(page, size, sortBy, sortDir, status, customer, invoiceNumber, batchId));
    }

    @GetMapping("/cashflow")
    public ResponseEntity<CashflowForecastDto> getCashflowForecast(
            @RequestParam(value = "period", required = false) String period,
            @RequestParam(value = "fromDate", required = false) String fromDate,
            @RequestParam(value = "toDate", required = false) String toDate
    ) {
        return ResponseEntity.ok(service.getCashflowForecast(period, fromDate, toDate));
    }

    @PostMapping("/{id}/reprocess")
    public ResponseEntity<Invoice> reprocess(@PathVariable Long id) {
        return ResponseEntity.ok(service.reprocessInvoice(id));
    }

    @PostMapping("/{id}/mark-paid")
    public ResponseEntity<Invoice> markPaid(
            @PathVariable Long id,
            @RequestParam(value = "paymentReference", required = false) String paymentReference
    ) {
        return ResponseEntity.ok(service.markInvoicePaid(id, paymentReference));
    }

    @PostMapping("/{id}/mark-response")
    public ResponseEntity<Invoice> markResponse(@PathVariable Long id) {
        return ResponseEntity.ok(service.markInvoiceResponseReceived(id));
    }

    @PostMapping("/{id}/send")
    public ResponseEntity<Map<String, Object>> sendInvoice(
            @PathVariable Long id,
            @RequestParam(value = "email", required = false) String email
    ) {
        return ResponseEntity.ok(service.sendInvoiceEmail(id, email));
    }

    @GetMapping("/{id}/message-preview")
    public ResponseEntity<MessagePreviewDto> previewMessage(
            @PathVariable Long id,
            @RequestParam(value = "type", required = false) String type
    ) {
        return ResponseEntity.ok(service.previewInvoiceMessage(id, type));
    }

    @PostMapping("/reminders/send")
    public ResponseEntity<Map<String, Object>> sendReminders() {
        return ResponseEntity.ok(service.sendRemindersNow());
    }

    @PostMapping("/reminders/send-overdue")
    public ResponseEntity<Map<String, Object>> sendOverdueReminders() {
        return ResponseEntity.ok(service.sendOverdueRemindersNow());
    }

    @PostMapping("/email/test")
    public ResponseEntity<Map<String, Object>> sendTestEmail(
            @RequestParam("toEmail") String toEmail
    ) {
        return ResponseEntity.ok(service.sendTestEmail(toEmail));
    }

    @PostMapping(value = "/batch/upload", consumes = "multipart/form-data")
    public ResponseEntity<InvoiceBatch> uploadBatch(
            @RequestParam("invoicesZip") MultipartFile invoicesZip,
            @RequestParam(value = "mappingFile", required = false) MultipartFile mappingFile
    ) throws Exception {
        return ResponseEntity.ok(service.uploadBatch(invoicesZip, mappingFile));
    }

    @GetMapping("/batch/{batchId}")
    public ResponseEntity<InvoiceBatch> getBatch(@PathVariable Long batchId) {
        return ResponseEntity.ok(service.getBatch(batchId));
    }

    @PostMapping(value = "/mappings/upload", consumes = "multipart/form-data")
    public ResponseEntity<Map<String, Object>> uploadMappings(
            @RequestParam("mappingFile") MultipartFile mappingFile
    ) throws Exception {
        return ResponseEntity.ok(service.uploadCustomerMappings(mappingFile));
    }
}
