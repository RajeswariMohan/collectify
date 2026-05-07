package com.invoicechaser.repository;

import com.invoicechaser.model.InvoiceBatch;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

public interface InvoiceBatchRepository extends JpaRepository<InvoiceBatch, Long>, JpaSpecificationExecutor<InvoiceBatch> {
}
