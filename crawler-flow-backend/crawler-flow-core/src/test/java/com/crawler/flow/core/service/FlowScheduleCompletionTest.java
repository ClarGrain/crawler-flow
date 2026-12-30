package com.crawler.flow.core.service;

import static org.junit.jupiter.api.Assertions.*;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

class FlowScheduleCompletionTest {
 @Test void explicitWorkingAndHolidayOverridesUseFlowTimezone(){
  var p=new LinkedHashMap<String,Object>(FlowScheduleService.normalize(Map.of("timezone","Asia/Shanghai","weekdays","1,2,3,4,5","excludedDates","2027-01-01","includedDates","2027-01-02")));
  assertFalse(FlowScheduleService.allowed(p,Date.from(Instant.parse("2027-01-01T01:00:00Z"))));
  assertTrue(FlowScheduleService.allowed(p,Date.from(Instant.parse("2027-01-02T01:00:00Z"))));
  assertFalse(FlowScheduleService.allowed(p,Date.from(Instant.parse("2027-01-03T01:00:00Z"))));
 }
 @Test void invalidZoneAndUnboundedCalendarsAreRejected(){
  assertThrows(DateTimeException.class,()->FlowScheduleService.normalize(Map.of("timezone","bad")));
  assertThrows(IllegalArgumentException.class,()->FlowScheduleService.normalize(Map.of("weekdays","0")));
  assertThrows(IllegalArgumentException.class,()->FlowScheduleService.normalize(Map.of("misfirePolicy","bad")));
 }
 @Test void actualNextFireSkipsHolidayWithoutScanningEverySecond(){
  FlowScheduleService service=new FlowScheduleService(new JdbcTemplate(){
   @Override public List<Map<String,Object>> queryForList(String sql,Object...args){
    return List.of(Map.of("timezone","Asia/Shanghai","weekdays","1,2,3,4,5","excluded_dates","2027-01-01","included_dates","","misfire_policy","skip"));
   }
  });
  assertEquals(Instant.parse("2027-01-04T01:00:00Z"),service.nextFire("f","0 0 9 * * ?",Date.from(Instant.parse("2027-01-01T00:00:00Z"))).toInstant());
 }
 @Test void durableRecoveryDoesNotReplayStartedTasksAndRetainsQueueOrder(){
  List<String> sqls=new ArrayList<>();
  ExecutionQueueJournal journal=new ExecutionQueueJournal(new JdbcTemplate(){
   @Override @SuppressWarnings("unchecked") public <T>T queryForObject(String sql,Class<T> type){return (T)Long.valueOf(1000);}
   @Override @SuppressWarnings("unchecked") public <T>T queryForObject(String sql,Class<T> type,Object...args){return (T)Long.valueOf(1000);}
   @Override public int update(String sql,Object...args){sqls.add(sql);return 1;}
   @Override public List<Map<String,Object>> queryForList(String sql,Object...args){sqls.add(sql);return List.of();}
   @Override public List<Map<String,Object>> queryForList(String sql){sqls.add(sql);return List.of();}
  });
  journal.recover();
  assertTrue(sqls.get(0).contains("lease_until<"));
  assertTrue(sqls.get(1).contains("state='RUNNING'"));
  assertTrue(sqls.get(sqls.size()-1).contains("q.state='QUEUED'"));
  assertTrue(sqls.get(sqls.size()-1).contains("q.priority,q.queued_at,q.id"));
 }
}
