package com.invoicechaser.repository;

import com.invoicechaser.model.Invoice;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;

public interface InvoiceRepository extends JpaRepository<Invoice, Long>, JpaSpecificationExecutor<Invoice> {
    List<Invoice> findByDueDateLessThanEqualAndStatusIn(LocalDate dueDate, Collection<Invoice.Status> statuses);
    List<Invoice> findByStatusIn(Collection<Invoice.Status> statuses);
    long countByBatchId(Long batchId);
}
