package org.crawler.flow.core.repository;
import java.util.*;
import org.crawler.flow.core.model.Credential;
import org.springframework.data.jpa.repository.JpaRepository;
public interface CredentialRepository extends JpaRepository<Credential,String>{
    Optional<Credential> findByIdAndTenantId(String id,String tenantId);
    Optional<Credential> findByNameAndTenantId(String name,String tenantId);
    List<Credential> findAllByTenantIdOrderByCreateDateAsc(String tenantId);
}
