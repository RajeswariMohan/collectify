package com.invoicechaser.controller;

import com.invoicechaser.api.BatchSummaryDto;
import com.invoicechaser.api.PageResponse;
import com.invoicechaser.model.InvoiceBatch;
import com.invoicechaser.service.InvoiceService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/batches")
public class BatchController {

    private final InvoiceService invoiceService;

    public BatchController(InvoiceService invoiceService) {
        this.invoiceService = invoiceService;
    }

    @GetMapping
    public ResponseEntity<PageResponse<BatchSummaryDto>> listBatches(
            @RequestParam(value = "page", defaultValue = "0") int page,
            @RequestParam(value = "size", defaultValue = "20") int size,
            @RequestParam(value = "sortBy", required = false) String sortBy,
            @RequestParam(value = "sortDir", required = false) String sortDir,
            @RequestParam(value = "status", required = false) String status
    ) {
        return ResponseEntity.ok(invoiceService.listBatches(page, size, sortBy, sortDir, status));
    }

    @GetMapping("/{batchId}")
    public ResponseEntity<InvoiceBatch> getBatch(@PathVariable Long batchId) {
        return ResponseEntity.ok(invoiceService.getBatch(batchId));
    }
}
