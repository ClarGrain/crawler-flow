package org.crawler.flow.core.repository;
import org.crawler.flow.core.model.ExportTask;
import org.springframework.data.jpa.repository.JpaRepository;
public interface ExportTaskRepository extends JpaRepository<ExportTask, String> { }
