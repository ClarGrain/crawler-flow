package com.crawler.flow.core.repository;
import java.util.*;
import com.crawler.flow.core.model.Credential;
import org.springframework.data.jpa.repository.JpaRepository;
public interface CredentialRepository extends JpaRepository<Credential,String>{
    Optional<Credential> findByIdAndTenantId(String id,String tenantId);
    Optional<Credential> findByNameAndTenantId(String name,String tenantId);
    List<Credential> findAllByTenantIdOrderByCreateDateAsc(String tenantId);
}
