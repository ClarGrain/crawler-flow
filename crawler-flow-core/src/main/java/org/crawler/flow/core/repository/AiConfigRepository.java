package org.crawler.flow.core.repository;

import org.crawler.flow.core.model.AiConfig;
import org.springframework.data.jpa.repository.JpaRepository;

/** AI 配置仓库：单例行 id=default，读写见 AiConfigService。 */
public interface AiConfigRepository extends JpaRepository<AiConfig, String> {
}
