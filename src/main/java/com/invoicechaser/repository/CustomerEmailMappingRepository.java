package com.invoicechaser.repository;

import com.invoicechaser.model.CustomerEmailMapping;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface CustomerEmailMappingRepository extends JpaRepository<CustomerEmailMapping, Long> {
    Optional<CustomerEmailMapping> findByCustomerUid(String customerUid);
    Optional<CustomerEmailMapping> findByEmailIgnoreCase(String email);
    boolean existsByEmailIgnoreCaseAndIdNot(String email, Long id);
    List<CustomerEmailMapping> findByCustomerNameIgnoreCase(String customerName);
}
