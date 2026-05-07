package com.invoicechaser.controller;

import com.invoicechaser.api.InboundEmailResponseDto;
import com.invoicechaser.api.PageResponse;
import com.invoicechaser.api.ReplyToInboundEmailRequest;
import com.invoicechaser.service.InboundEmailResponseService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/responses")
public class InboundEmailResponseController {
    private final InboundEmailResponseService inboundEmailResponseService;

    public InboundEmailResponseController(InboundEmailResponseService inboundEmailResponseService) {
        this.inboundEmailResponseService = inboundEmailResponseService;
    }

    @GetMapping
    public ResponseEntity<PageResponse<InboundEmailResponseDto>> listResponses(
            @RequestParam(value = "page", defaultValue = "0") int page,
            @RequestParam(value = "size", defaultValue = "20") int size,
            @RequestParam(value = "customer", required = false) String customer,
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "responseType", required = false) String responseType,
            @RequestParam(value = "fromDate", required = false) String fromDate,
            @RequestParam(value = "toDate", required = false) String toDate
    ) {
        return ResponseEntity.ok(inboundEmailResponseService.listResponses(page, size, customer, status, responseType, fromDate, toDate));
    }

    @PostMapping("/sync")
    public ResponseEntity<Map<String, Object>> syncInbox(
            @RequestParam(value = "fromDate", required = false) String fromDate,
            @RequestParam(value = "toDate", required = false) String toDate
    ) {
        return ResponseEntity.ok(inboundEmailResponseService.syncInbox(fromDate, toDate));
    }

    @PostMapping("/{id}/reply")
    public ResponseEntity<InboundEmailResponseDto> reply(
            @PathVariable Long id,
            @RequestBody ReplyToInboundEmailRequest request
    ) {
        return ResponseEntity.ok(inboundEmailResponseService.replyToResponse(id, request.body()));
    }
}
