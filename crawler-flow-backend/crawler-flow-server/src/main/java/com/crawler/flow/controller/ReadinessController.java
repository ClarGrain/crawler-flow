package com.crawler.flow.controller;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** Readiness probe without exposing database settings or diagnostics. */
@RestController
public class ReadinessController {
    private final JdbcTemplate jdbc;

    public ReadinessController(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @GetMapping("/health/ready")
    public ResponseEntity<String> ready() {
        try {
            jdbc.queryForObject("SELECT 1", Integer.class);
            return ResponseEntity.ok("ready");
        } catch (RuntimeException unavailable) {
            return ResponseEntity.status(503).body("unavailable");
        }
    }
}
