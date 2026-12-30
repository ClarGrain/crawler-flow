package com.crawler.flow.core.config;

import javax.sql.DataSource;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.stereotype.Component;

@Component
@Order(2)
public class OperationsSchema implements ApplicationRunner {
    private final DataSource source;
    public OperationsSchema(DataSource source) { this.source=source; }

    @Override public void run(ApplicationArguments args) {
        new ResourceDatabasePopulator(new ClassPathResource("workspace-operations.sql")).execute(source);
    }
}
