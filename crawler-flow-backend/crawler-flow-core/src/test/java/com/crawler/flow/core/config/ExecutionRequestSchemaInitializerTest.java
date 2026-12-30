package com.crawler.flow.core.config;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.junit.jupiter.api.Assertions.*;

class ExecutionRequestSchemaInitializerTest {
    @Test void preinstalledTableDoesNotRequireReferencesOnEveryStartup() {
        List<String> ddl = new ArrayList<>();
        JdbcTemplate db = new JdbcTemplate() {
            @Override public <T> T queryForObject(String sql, Class<T> type) {
                assertTrue(sql.contains("sp_execution_request_log"));
                return type.cast(Integer.valueOf(1));
            }
            @Override public void execute(String sql) { ddl.add(sql); }
        };
        new ExecutionRequestSchemaInitializer(db).run(null);
        assertTrue(ddl.isEmpty(), "Existing schema should not require DDL privileges");
    }
}
