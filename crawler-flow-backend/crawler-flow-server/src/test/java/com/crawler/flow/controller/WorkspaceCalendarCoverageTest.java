package com.crawler.flow.controller;

import java.time.*;
import java.util.*;
import com.crawler.flow.core.service.FlowScheduleService;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class WorkspaceCalendarCoverageTest {
    private static class Policies extends FlowScheduleService {
        int reads;
        Policies(){super(null);}
        @Override public Map<String,Object> options(String id){
            reads++;
            return Map.of("timezone",id.equals("B")?"Asia/Shanghai":"UTC","weekdays","1,2,3,4,5,6,7",
                    "includedDates","","excludedDates","","misfirePolicy","skip");
        }
    }
    private static Map<String,Object> row(String id,String cron,String enabled){
        return new LinkedHashMap<>(Map.of("id",id,"name","流程 "+id,"cron",cron,"enabled",enabled));
    }
    private static List<Map<String,Object>> rows(){
        return List.of(row("A","0 0 * * * ?","1"),row("B","0 0 15 * * ?","1"),row("disabled","0 0 7 * * ?","0"));
    }
    @SuppressWarnings("unchecked")
    private static List<Map<String,Object>> conflicts(Map<String,Object> result){return (List<Map<String,Object>>)result.get("conflicts");}
    @SuppressWarnings("unchecked")
    private static Map<String,Object> coverage(Map<String,Object> result){return (Map<String,Object>)result.get("conflictCoverage");}
    @Test void detectsEighthDailyEventAcrossTimeZonesAndReadsPolicyOnlyOnce(){
        var policies=new Policies();var rows=rows();
        var result=WorkspaceController.calendarPreview(rows,policies,LocalDate.of(2026,12,30),ZoneOffset.UTC,1000,100);
        assertEquals(3,policies.reads);
        assertEquals(7,((List<?>)((List<?>)rows.get(0).get("days")).get(0)).size());
        assertEquals(7,conflicts(result).size());
        assertTrue((Boolean)coverage(result).get("complete"));
        assertEquals("2026-12-30T07:00:00Z",conflicts(result).get(0).get("instant"));
        assertEquals(2,conflicts(result).get(0).get("flows"));
        assertTrue(conflicts(result).get(0).toString().contains("Asia/Shanghai"));
        assertTrue(conflicts(result).get(0).toString().contains("2026-12-30T15:00"));
    }
    @Test void budgetExcludesWholeCollisionGroupAndDisclosesCoverage(){
        var result=WorkspaceController.calendarPreview(rows(),new Policies(),LocalDate.of(2026,12,30),ZoneOffset.UTC,8,100);
        assertFalse((Boolean)coverage(result).get("complete"));
        assertEquals(7,coverage(result).get("checkedEvents"));
        assertEquals("2026-12-30T07:00:00Z",coverage(result).get("until"));
        assertEquals("2027-01-06T00:00:00Z",coverage(result).get("requestedUntil"));
        assertEquals(0,conflicts(result).size());
    }
    @Test void cappedConflictListingStillReportsTotalAndInvalidFlows(){
        var rows=new ArrayList<>(rows());rows.add(row("bad","invalid","1"));
        var result=WorkspaceController.calendarPreview(rows,new Policies(),LocalDate.of(2026,12,30),ZoneOffset.UTC,1000,1);
        assertFalse((Boolean)coverage(result).get("complete"));
        assertTrue((Boolean)coverage(result).get("resultsTruncated"));
        assertEquals(7,coverage(result).get("conflictCount"));
        assertEquals(1,conflicts(result).size());
        assertEquals(1,((List<?>)coverage(result).get("excludedFlows")).size());
    }
}
