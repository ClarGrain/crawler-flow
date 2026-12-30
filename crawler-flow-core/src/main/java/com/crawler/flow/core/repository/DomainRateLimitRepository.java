package com.crawler.flow.core.repository;
import java.util.*;
import com.crawler.flow.core.model.DomainRateLimit;
import org.springframework.data.jpa.repository.JpaRepository;
public interface DomainRateLimitRepository extends JpaRepository<DomainRateLimit,String>{
    List<DomainRateLimit> findByEnabledOrderByCreateDateAsc(String enabled);
    List<DomainRateLimit> findAllByOrderByCreateDateAsc();
    Optional<DomainRateLimit> findByDomainIgnoreCase(String domain);
}
