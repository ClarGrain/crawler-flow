package com.crawler.flow.controller;

import java.lang.reflect.Proxy;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Date;
import jakarta.servlet.http.HttpServletRequest;
import com.crawler.flow.core.model.ExecutionRecord;
import com.crawler.flow.core.service.ExecutionRecordService;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Page;
import static org.junit.jupiter.api.Assertions.*;

class ExecutionDateRangeTest {
    static class Records extends ExecutionRecordService {
        Date from, to;
        String flow, status, trigger, category, keyword;
        int calls;
        Records() { super(null); }
        @Override public Page<ExecutionRecord> filteredRange(String tenant, String flow, String status,
                String trigger, Integer days, String category, String keyword, Date from, Date to,
                int page, int size, Long minDuration, Long maxDuration, Integer minOutput, Integer maxOutput) {
            calls++; this.from=from; this.to=to; this.flow=flow; this.status=status;
            this.trigger=trigger; this.category=category; this.keyword=keyword;
            return Page.empty();
        }
    }
    static ExecutionRecordController controller(Records records) throws Exception {
        var controller=new ExecutionRecordController(records);
        var field=ExecutionRecordController.class.getDeclaredField("request");
        field.setAccessible(true);
        field.set(controller, Proxy.newProxyInstance(HttpServletRequest.class.getClassLoader(),
                new Class[]{HttpServletRequest.class}, (proxy, method, args)->null));
        return controller;
    }
    static void list(ExecutionRecordController controller, String from, String to) {
        controller.list(1,20,"flow","FAILED","MANUAL",7,"NETWORK","采集",from,to);
    }
    static Date date(String value) {
        return Date.from(LocalDate.parse(value).atStartOfDay(ZoneId.of("Asia/Shanghai")).toInstant());
    }
    @Test void businessDayBoundaryIsIndependentOfJvmTimezone() throws Exception {
        java.util.TimeZone original=java.util.TimeZone.getDefault();
        try {
            java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("UTC"));
            var records=new Records(); var controller=controller(records);
            list(controller,"2026-12-30","2026-12-30");
            assertEquals(java.time.Instant.parse("2026-12-29T16:00:00Z"),records.from.toInstant());
            assertEquals(java.time.Instant.parse("2026-12-30T16:00:00Z"),records.to.toInstant());
        } finally {
            java.util.TimeZone.setDefault(original);
        }
    }
    @Test void invalidDatesBecomeChineseBadRequestsBeforeQuery() throws Exception {
        var records=new Records(); var controller=controller(records);
        for (String field : new String[]{"from","to"}) {
            for (String value : new String[]{"bad","2026-2-03","2026-02-29","2026-04-31",
                    "2026-13-01","2026-00-01","2026-01-00","0000-01-01","+999999999-12-31","10000-01-01"}) {
                RuntimeException error=assertThrows(RuntimeException.class,
                        ()->list(controller, field.equals("from")?value:null, field.equals("to")?value:null));
                var handler=new GlobalExceptionHandler();
                var response=error instanceof IllegalArgumentException illegal
                        ? handler.handleIllegalArgument(illegal) : handler.handleException(error);
                assertEquals(400,response.getStatusCode().value(),field+"="+value);
                String message=response.getBody().getMessage();
                assertTrue(message.contains(field),message);
                assertTrue(message.contains("YYYY-MM-DD"),message);
                assertTrue(message.contains("日期"),message);
            }
        }
        assertEquals(0,records.calls);
    }
    @Test void reversedDatesFailBeforeQuery() throws Exception {
        var records=new Records(); var controller=controller(records);
        var error=assertThrows(IllegalArgumentException.class,()->list(controller,"2026-12-02","2026-12-01"));
        assertTrue(error.getMessage().contains("from")); assertTrue(error.getMessage().contains("to"));
        assertTrue(error.getMessage().contains("YYYY-MM-DD"));
        assertEquals(400,new GlobalExceptionHandler().handleIllegalArgument(error).getStatusCode().value());
        assertEquals(0,records.calls);
    }
    @Test void emptyOneSidedAndSameDayRetainInclusiveEndAndOtherFilters() throws Exception {
        var records=new Records(); var controller=controller(records);
        list(controller,null,""); assertNull(records.from); assertNull(records.to);
        list(controller," ","  "); assertNull(records.from); assertNull(records.to);
        list(controller,"2024-02-29",null); assertEquals(date("2024-02-29"),records.from); assertNull(records.to);
        list(controller,null,"2024-02-29"); assertNull(records.from); assertEquals(date("2024-03-01"),records.to);
        list(controller,"2024-02-29","2024-02-29");
        assertEquals(date("2024-02-29"),records.from); assertEquals(date("2024-03-01"),records.to);
        assertEquals("flow",records.flow); assertEquals("FAILED",records.status);
        assertEquals("MANUAL",records.trigger); assertEquals("NETWORK",records.category); assertEquals("采集",records.keyword);
        list(controller,"0001-01-01","9999-12-31");
        assertEquals(date("0001-01-01"),records.from); assertNull(records.to);
    }
}
