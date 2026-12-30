package com.crawler.flow.core.repository;

import java.util.List;

import com.crawler.flow.core.model.ProxyConfig;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ProxyConfigRepository extends JpaRepository<ProxyConfig, String> {

	List<ProxyConfig> findByEnabledOrderByCreateDateAsc(String enabled);
}
