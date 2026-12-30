package org.crawler.flow.core.service;

import java.time.Duration;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import jakarta.annotation.PreDestroy;
import org.crawler.flow.core.http.GuardedHttp;
import org.crawler.flow.core.model.AlertRecord;
import org.crawler.flow.core.model.AlertRule;
import org.crawler.flow.core.repository.AlertRecordRepository;
import org.crawler.flow.core.repository.AlertRuleRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import com.alibaba.fastjson2.JSON;

/** Durable retry ledger. Tests override deliver and never send a webhook. */
@Service
public class AlertNotificationService {
    private final JdbcTemplate jdbc;
    private final AlertRecordRepository records;
    private final AlertRuleRepository rules;
    private final Set<String> active=ConcurrentHashMap.newKeySet();
    private final ExecutorService executor=new java.util.concurrent.ThreadPoolExecutor(2,2,0,java.util.concurrent.TimeUnit.MILLISECONDS,new java.util.concurrent.ArrayBlockingQueue<>(128),r->{Thread t=new Thread(r,"alert-delivery");t.setDaemon(true);return t;},new java.util.concurrent.ThreadPoolExecutor.AbortPolicy());
    public AlertNotificationService(JdbcTemplate jdbc,AlertRecordRepository records,AlertRuleRepository rules){this.jdbc=jdbc;this.records=records;this.rules=rules;}
    public synchronized void enqueue(AlertRule rule,AlertRecord record){
        if(rule.getWebhookUrl()==null||rule.getWebhookUrl().isBlank())return;
        if(active.contains(record.getId()))throw new IllegalStateException("通知正在投递，请勿重复提交");
        List<Map<String,Object>> existing=jdbc.queryForList("select last_attempt,next_retry from sp_alert_delivery where id=?",record.getId());
        if(!existing.isEmpty()&&existing.get(0).get("last_attempt") instanceof Date d&&System.currentTimeMillis()-d.getTime()<30000)throw new IllegalStateException("请等待30秒后再重发");
        jdbc.update("insert into sp_alert_delivery(id,attempts,next_retry) values(?,0,?) on duplicate key update attempts=0,next_retry=values(next_retry)",record.getId(),new Date());
        schedule(record.getId());
    }
    @Scheduled(initialDelay=30000, fixedDelayString="${crawler.alert.retry-delay-ms:30000}")
    public void retryDue(){
        for(String id:jdbc.queryForList("select id from sp_alert_delivery where next_retry<=? and attempts<3 limit 100",String.class,new Date()))schedule(id);
    }
    private void schedule(String id){
        try { executor.submit(()->attempt(id)); }
        catch(java.util.concurrent.RejectedExecutionException full){
            // Durable next_retry remains due and will be picked up by the next scheduler tick.
        }
    }
    void attempt(String id){
        if(!active.add(id))return;
        try{
            int claimed=jdbc.update("update sp_alert_delivery set attempts=attempts+1,last_attempt=?,next_retry=null where id=? and next_retry<=? and attempts<3",new Date(),id,new Date());
            if(claimed==0)return;
            AlertRecord record=records.findById(id).orElse(null);if(record==null)return;
            AlertRule rule=rules.findById(record.getRuleId()).orElse(null);if(rule==null||!"1".equals(rule.getEnabled()))return;
            int attempts=((Number)jdbc.queryForMap("select attempts from sp_alert_delivery where id=?",id).get("attempts")).intValue();
            try{
                int status=deliver(rule.getWebhookUrl(),JSON.toJSONString(record));
                if(status<200||status>=300)throw new IllegalStateException("HTTP "+status);
                record.setNotified("1");records.save(record);
                jdbc.update("update sp_alert_delivery set last_error=null,next_retry=null where id=?",id);
            }catch(Exception e){
                boolean resolved=records.findById(id).map(r->"RESOLVED".equals(r.getStatus())).orElse(true);
                Date next=attempts<3&&!resolved?new Date(System.currentTimeMillis()+backoffMillis(attempts)):null;
                jdbc.update("update sp_alert_delivery set last_error=?,next_retry=? where id=?",e instanceof IllegalStateException?e.getMessage():e.getClass().getSimpleName(),next,id);
            }
        }finally{active.remove(id);}
    }
    protected int deliver(String url,String body) throws java.io.IOException,InterruptedException{return GuardedHttp.send("POST",url,Map.of("Content-Type","application/json"),body,Duration.ofSeconds(3),Duration.ofSeconds(5)).status();}
    public static long backoffMillis(int attempt){return Math.min(900000L,30000L*(1L<<Math.min(5,Math.max(0,attempt-1))));}
    public Map<String,Object> state(String id){var rows=jdbc.queryForList("select attempts,last_error,next_retry,last_attempt,process_note,handled_by,resolved_at from sp_alert_delivery where id=?",id);return rows.isEmpty()?Map.of():rows.get(0);}
    public void resolve(String id,String note,String user){jdbc.update("insert into sp_alert_delivery(id,process_note,handled_by,resolved_at) values(?,?,?,?) on duplicate key update process_note=values(process_note),handled_by=values(handled_by),resolved_at=values(resolved_at),next_retry=null",id,note.substring(0,Math.min(1000,note.length())),user,new Date());}
    @PreDestroy public void close(){executor.shutdownNow();}
}
