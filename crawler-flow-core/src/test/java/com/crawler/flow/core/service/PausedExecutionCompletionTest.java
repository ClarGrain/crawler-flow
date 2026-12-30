package com.crawler.flow.core.service;

import static org.junit.jupiter.api.Assertions.*;
import java.util.*;
import com.crawler.flow.core.model.AlertRule;
import com.crawler.flow.core.model.ExecutionRecord;
import org.junit.jupiter.api.Test;

class PausedExecutionCompletionTest {
    private static ExecutionRecord row(String state,int count) {
        ExecutionRecord record=new ExecutionRecord();record.setStatus(state);record.setOutputCount(count);
        record.setDurationMs(1000L);record.setFailureCategory("OUTPUT_STORAGE");return record;
    }
    private static AlertRule rule(String type,double threshold) {
        AlertRule rule=new AlertRule();rule.setType(type);rule.setThreshold(threshold);return rule;
    }
    @Test void pausedExecutionsAreExcludedFromAllCompletedMetrics() {
        for(String type:List.of("MIN_ROWS","SLOW_EXECUTION","STORAGE_FAILURE","EMPTY_STREAK")) {
            assertNull(AlertService.metricViolation(rule(type,1),List.of(row("PAUSED",0))),type);
        }
        assertNull(AlertService.metricViolation(rule("EMPTY_STREAK",2),
            List.of(row("PAUSED",0),row("SUCCESS",0))));
        assertNotNull(AlertService.metricViolation(rule("EMPTY_STREAK",2),
            List.of(row("PAUSED",5),row("SUCCESS",0),row("SUCCESS",0))));
        assertNotNull(AlertService.metricViolation(rule("MIN_ROWS",1),List.of(row("SUCCESS",0))));
    }
    @Test void pausedAndQueuedQualityDoesNotDescribePartialOutputAsFinished() {
        for(String state:List.of("RUNNING","QUEUED","PAUSED")) {
            Map<String,Object> quality=PlatformService.scoreQuality(state,null,0,null);
            assertEquals(80,quality.get("score"),state);
            assertFalse(String.valueOf(quality.get("suggestions")).contains("本次产出 0 行"),state);
        }
        assertTrue(String.valueOf(PlatformService.scoreQuality("SUCCESS",null,0,null).get("suggestions")).contains("本次产出 0 行"));
    }
}
