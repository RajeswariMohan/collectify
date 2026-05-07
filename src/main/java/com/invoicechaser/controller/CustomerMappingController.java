package com.invoicechaser.controller;

import com.invoicechaser.api.CustomerMappingDto;
import com.invoicechaser.api.PageResponse;
import com.invoicechaser.api.UpsertCustomerMappingRequest;
import com.invoicechaser.model.CustomerEmailMapping;
import com.invoicechaser.service.CustomerMappingService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.stream.Collectors;

@RestController
@RequestMapping("/customers")
public class CustomerMappingController {
    private final CustomerMappingService customerMappingService;

    public CustomerMappingController(CustomerMappingService customerMappingService) {
        this.customerMappingService = customerMappingService;
    }

    @GetMapping
    public ResponseEntity<PageResponse<CustomerMappingDto>> listMappings(
            @RequestParam(value = "page", defaultValue = "0") int page,
            @RequestParam(value = "size", defaultValue = "20") int size,
            @RequestParam(value = "sortBy", required = false) String sortBy,
            @RequestParam(value = "sortDir", required = false) String sortDir
    ) {
        var result = customerMappingService.listMappings(page, size, sortBy, sortDir);
        return ResponseEntity.ok(new PageResponse<>(
                result.getContent().stream().map(CustomerMappingDto::fromEntity).collect(Collectors.toList()),
                result.getTotalElements(),
                result.getTotalPages(),
                result.getNumber(),
                result.getSize()
        ));
    }

    @PostMapping
    public ResponseEntity<CustomerMappingDto> createMapping(@RequestBody UpsertCustomerMappingRequest request) {
        CustomerEmailMapping created = customerMappingService.upsertMapping(
                null,
                request.customerName(),
                request.email()
        );
        return ResponseEntity.ok(CustomerMappingDto.fromEntity(created));
    }

    @PutMapping("/{id}")
    public ResponseEntity<CustomerMappingDto> updateMapping(
            @PathVariable Long id,
            @RequestBody UpsertCustomerMappingRequest request
    ) {
        CustomerEmailMapping updated = customerMappingService.upsertMapping(
                id,
                request.customerName(),
                request.email()
        );
        return ResponseEntity.ok(CustomerMappingDto.fromEntity(updated));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> deleteMapping(@PathVariable Long id) {
        customerMappingService.deleteMapping(id);
        return ResponseEntity.noContent().build();
    }
}
