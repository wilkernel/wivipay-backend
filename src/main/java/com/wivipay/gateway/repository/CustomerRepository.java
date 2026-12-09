package com.wivipay.gateway.repository;

import com.wivipay.gateway.model.Customer;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.stereotype.Repository;

import java.util.Optional;
import java.util.UUID;

@Repository
public interface CustomerRepository extends JpaRepository<Customer, UUID>, 
                                        JpaSpecificationExecutor<Customer> {
    
    Optional<Customer> findByExternalId(String externalId);
    
    boolean existsByExternalId(String externalId);
    
    boolean existsByEmail(String email);
    
    boolean existsByDocument(String document);

    boolean existsByExternalIdAndIdNot(String externalId, UUID id);

    boolean existsByEmailAndIdNot(String email, UUID id);

    boolean existsByDocumentAndIdNot(String document, UUID id);
}
