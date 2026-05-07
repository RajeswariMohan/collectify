package com.invoicechaser.repository;

import com.invoicechaser.model.InboundEmailResponse;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface InboundEmailResponseRepository extends JpaRepository<InboundEmailResponse, Long>, JpaSpecificationExecutor<InboundEmailResponse> {
    Optional<InboundEmailResponse> findByMessageId(String messageId);
    List<InboundEmailResponse> findByStatus(String status);

    @Query("""
            select r from InboundEmailResponse r
            where r.invoiceId in :invoiceIds
              and r.receivedAt = (
                  select max(r2.receivedAt)
                  from InboundEmailResponse r2
                  where r2.invoiceId = r.invoiceId
              )
            """)
    List<InboundEmailResponse> findLatestByInvoiceIds(@Param("invoiceIds") Collection<Long> invoiceIds);
}
