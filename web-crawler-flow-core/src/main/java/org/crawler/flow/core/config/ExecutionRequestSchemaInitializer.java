package org.crawler.flow.core.config;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Incremental request diagnostics schema. Execution deletion also removes request bodies. */
@Component
@Order(2)
public class ExecutionRequestSchemaInitializer implements ApplicationRunner {
    private final JdbcTemplate db;
    public ExecutionRequestSchemaInitializer(JdbcTemplate db){this.db=db;}
    @Override public void run(ApplicationArguments args){
        // MySQL 即使遇到 IF NOT EXISTS 也会校验外键的 REFERENCES 权限。
        // 已由初始化脚本安装的表无需让运行账号反复执行 DDL。
        Integer existing = db.queryForObject("""
            select count(*) from information_schema.tables
            where table_schema=database() and table_name='sp_execution_request_log'
            """, Integer.class);
        if (existing != null && existing > 0) return;
        db.execute("""
            create table if not exists sp_execution_request_log (
                id varchar(32) primary key, execution_id varchar(32) not null,
                node_id varchar(64),node_name varchar(128),node_shape varchar(32),attempt int,
                method varchar(16),url varchar(1024),status_code int,success boolean,
                duration_ms bigint,started_at datetime(3),error_message varchar(128),
                response_body text,body_truncated boolean,
                key idx_request_log_execution (execution_id,started_at,id),
                constraint fk_request_log_execution foreign key(execution_id)
                    references sp_execution_record(id) on delete cascade
            )
            """);
    }
}
