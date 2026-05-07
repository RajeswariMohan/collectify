package com.invoicechaser.api;

public record UpsertCustomerMappingRequest(
        String customerName,
        String email
) {
}
