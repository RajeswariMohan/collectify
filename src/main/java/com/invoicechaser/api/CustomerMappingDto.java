package com.invoicechaser.api;

import com.invoicechaser.model.CustomerEmailMapping;

import java.time.LocalDateTime;

public record CustomerMappingDto(
        Long id,
        String customerName,
        String email,
        String sourceFileName,
        LocalDateTime updatedAt
) {
    public static CustomerMappingDto fromEntity(CustomerEmailMapping entity) {
        return new CustomerMappingDto(
                entity.getId(),
                entity.getCustomerName(),
                entity.getEmail(),
                entity.getSourceFileName(),
                entity.getUpdatedAt()
        );
    }
}
