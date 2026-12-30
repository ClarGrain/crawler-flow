package com.crawler.flow.core.service;
import static org.junit.jupiter.api.Assertions.*;
import java.util.*;
import java.lang.reflect.Proxy;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import com.crawler.flow.core.model.*;
import com.crawler.flow.core.repository.*;
import org.springframework.jdbc.core.JdbcTemplate;
class AlertUpgradeTest {
 ExecutionRecord row(int count,long duration,String category){ExecutionRecord r=new ExecutionRecord();r.setStatus("SUCCESS");r.setOutputCount(count);r.setDurationMs(duration);r.setFailureCategory(category);return r;}
 AlertRule rule(String type,double n){AlertRule r=new AlertRule();r.setType(type);r.setThreshold(n);r.setEnabled("1");r.setWebhookUrl("https://example.invalid/never-contacted");return r;}
 @Test void metricRulesDetectActualCompletedResults(){
  assertNotNull(AlertService.metricViolation(rule("MIN_ROWS",10),List.of(row(3,1,null))));
  assertNull(AlertService.metricViolation(rule("MIN_ROWS",10),List.of(row(10,1,null))));
  assertNotNull(AlertService.metricViolation(rule("EMPTY_STREAK",2),List.of(row(0,1,null),row(0,2,null))));
  assertNull(AlertService.metricViolation(rule("EMPTY_STREAK",2),List.of(row(0,1,null),row(2,2,null))));
  assertNotNull(AlertService.metricViolation(rule("SLOW_EXECUTION",100),List.of(row(1,101,null))));
  assertNotNull(AlertService.metricViolation(rule("STORAGE_FAILURE",1),List.of(row(20,1,"OUTPUT_STORAGE"))));
  ExecutionRecord queued=row(0,1,null);queued.setStatus("QUEUED");assertNull(AlertService.metricViolation(rule("MIN_ROWS",10),List.of(queued)));
 }
 @SuppressWarnings("unchecked") @Test void simulatedDeliveryFailureSchedulesBoundedBackoffWithoutNetwork(){
  List<Object[]> updates=new ArrayList<>();AtomicInteger attempt=new AtomicInteger();
  JdbcTemplate jdbc=new JdbcTemplate(){@Override public int update(String sql,Object...args){updates.add(new Object[]{sql,args});if(sql.contains("attempts=attempts+1"))attempt.incrementAndGet();return 1;}@Override public Map<String,Object> queryForMap(String sql,Object...args){return Map.of("attempts",attempt.get());}};
  AlertRecord record=new AlertRecord();record.setId("r");record.setRuleId("rule");
  AlertRecordRepository records=(AlertRecordRepository)Proxy.newProxyInstance(getClass().getClassLoader(),new Class[]{AlertRecordRepository.class},(p,m,a)->m.getName().equals("findById")?Optional.of(record):record);
  AlertRuleRepository rules=(AlertRuleRepository)Proxy.newProxyInstance(getClass().getClassLoader(),new Class[]{AlertRuleRepository.class},(p,m,a)->Optional.of(rule("MIN_ROWS",10)));
  AlertNotificationService notifications=new AlertNotificationService(jdbc,records,rules){@Override protected int deliver(String url,String body){return 503;}};
  try{notifications.attempt("r");assertEquals(1,attempt.get());Object[] failure=(Object[])updates.get(updates.size()-1)[1];assertEquals("HTTP 503",failure[0]);assertNotNull(failure[1]);assertEquals("0",record.getNotified());assertEquals(30000,AlertNotificationService.backoffMillis(1));assertEquals(60000,AlertNotificationService.backoffMillis(2));}finally{notifications.close();}
 }
}
