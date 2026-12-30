package org.crawler.flow.core.service;

import java.util.*;
import java.util.function.Supplier;
import java.nio.charset.StandardCharsets;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.transaction.annotation.Transactional;
import com.alibaba.fastjson2.JSON;
import org.crawler.flow.core.model.CrawlerFlow;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.*;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * Durable waiting admission. Only authenticated ciphertext is restartable.
 * With no persistent credential key, work can execute in memory but its parameters are never written in clear.
 */
@Service @Order(3)
public class ExecutionQueueJournal implements ApplicationRunner {
    private final JdbcTemplate jdbc;
    private final String owner=UUID.randomUUID().toString();
    @Autowired(required=false) private CredentialCrypto crypto;
    @org.springframework.beans.factory.annotation.Value("${crawler.execution.dedup-secret:${crawler.export.sign-secret:web-crawler-flow-change-me}}")
    private String requestKeySecret="web-crawler-flow-change-me";
    private volatile boolean ready;
    private volatile int decodeErrors;
    public int payloadErrors(){return decodeErrors;}
    public ExecutionQueueJournal(JdbcTemplate jdbc){this.jdbc=jdbc;}

    @Override public void run(ApplicationArguments args){
        jdbc.execute("""
            create table if not exists sp_execution_request (
              request_key varchar(64) primary key,execution_id varchar(32)
            )
            """);
        jdbc.execute("""
            create table if not exists sp_execution_queue(
              id varchar(32) primary key,flow_id varchar(64),flow_name varchar(128),flow_xml longtext,
              variables_json longtext,trigger_type varchar(16),next_fire datetime,state varchar(16),
              queued_at bigint,priority bigint default 0,owner varchar(64),lease_until bigint,
              payload_protection varchar(16)
            )
            """);
        String checkColumn="select count(*) from information_schema.columns where table_schema=database() "
                +"and table_name='sp_execution_queue' and column_name='payload_protection'";
        if (jdbc.queryForObject(checkColumn,Long.class)==0) {
            try {
                jdbc.execute("alter table sp_execution_queue add column payload_protection varchar(16)");
            } catch (org.springframework.jdbc.BadSqlGrammarException e) {
                if(jdbc.queryForObject(checkColumn,Long.class)==0)throw e;
            }
        }
        migrateLegacyPayloads();
        ready=true;
    }

    private void migrateLegacyPayloads(){
        // Earlier queue drafts stored raw snapshots. Never leave those snapshots in clear after upgrade.
        if(persistentPayloads()){
            for(int batch=0;batch<100;batch++){
                var rows=jdbc.queryForList("select id,flow_xml,variables_json from sp_execution_queue where payload_protection is null limit 64");
                if(rows.isEmpty())return;
                for(var row:rows){
                    String xml=row.get("flow_xml")==null?null:crypto.encrypt(String.valueOf(row.get("flow_xml")));
                    String variables=row.get("variables_json")==null?null:crypto.encrypt(String.valueOf(row.get("variables_json")));
                    if(xml!=null&&variables!=null)
                        jdbc.update("update sp_execution_queue set flow_xml=?,variables_json=?,payload_protection='ENCRYPTED' where id=? and payload_protection is null",xml,variables,row.get("id"));
                    else jdbc.update("update sp_execution_queue set flow_xml=null,variables_json=null,payload_protection='MEMORY_ONLY' where id=? and payload_protection is null",row.get("id"));
                }
            }
        }
        jdbc.update("update sp_execution_queue set flow_xml=null,variables_json=null,payload_protection='MEMORY_ONLY' where payload_protection is null");
    }

    public boolean persistentPayloads(){return crypto!=null&&crypto.isKeyConfigured()&&!crypto.isDevKey();}
    public String payloadProtection(){return persistentPayloads()?"ENCRYPTED":"MEMORY_ONLY";}
    private long now(){return jdbc.queryForObject("select cast(unix_timestamp(current_timestamp(3))*1000 as signed)",Long.class);}

    public void queued(String id,CrawlerFlow f,Map<String,Object> variables,String trigger,Date next){
        String json=JSON.toJSONString(variables);
        if(f.getXml()!=null&&f.getXml().length()>1000000)throw new IllegalArgumentException("排队流程定义超过1MB");
        if(json.length()>1000000)throw new IllegalArgumentException("排队参数超过1MB");
        String xml=null,parameters=null;
        if(persistentPayloads()){
            xml=crypto.encrypt(f.getXml());
            parameters=crypto.encrypt(json);
        }
        jdbc.update("""
            insert into sp_execution_queue(id,flow_id,flow_name,flow_xml,variables_json,trigger_type,
            next_fire,state,queued_at,priority,owner,lease_until,payload_protection)
            values(?,?,?,?,?,?,?,'QUEUED',?,0,?,?,?)
            """,id,f.getId(),f.getName(),xml,parameters,trigger,next,now(),owner,now()+120000,payloadProtection());
    }

    public record Reservation(String executionId,String state,boolean reused){}
    /** Only the key row is locked; neither snapshots nor secrets enter the request index. */
    @Transactional(propagation=org.springframework.transaction.annotation.Propagation.REQUIRES_NEW)
    public Reservation reserve(CrawlerFlow flow,Map<String,Object> variables,String trigger,Date next,Supplier<String> createRecord){
        if(jdbc==null){String id=createRecord.get();queued(id,flow,variables,trigger,next);return new Reservation(id,"QUEUED",false);}
        // 试跑与正式任务的持久化语义不同，用户参数相同也不能跨模式复用。
        String key=requestKey("TEST".equals(trigger) ? "trial:"+flow.getId() : flow.getId(),variables);
        jdbc.update("insert into sp_execution_request(request_key,execution_id) values(?,null) on duplicate key update request_key=values(request_key)",key);
        var locked=jdbc.queryForList("select execution_id from sp_execution_request where request_key=? for update",key);
        String prior=locked.isEmpty()?null:(String)locked.get(0).get("execution_id");
        if(prior!=null){
            var active=jdbc.queryForList("select q.id,coalesce(r.status,q.state) as state from sp_execution_queue q left join sp_execution_record r on r.id=q.id where q.id=?",prior);
            if(!active.isEmpty())return new Reservation(prior,Objects.toString(active.get(0).get("state"),"QUEUED"),true);
        }
        String id=createRecord.get();
        if(id==null)throw new IllegalStateException("执行记录未创建，任务未提交");
        queued(id,flow,variables,trigger,next);
        jdbc.update("update sp_execution_request set execution_id=? where request_key=?",id,key);
        return new Reservation(id,"QUEUED",false);
    }
    String requestKey(String flow,Map<String,Object> variables){
        String payload=JSON.toJSONString(canonical(variables==null?Map.of():variables));
        if(payload.length()>1000000)throw new IllegalArgumentException("排队参数超过1MB");
        try{
            Mac mac=Mac.getInstance("HmacSHA256");mac.init(new SecretKeySpec(requestKeySecret.getBytes(StandardCharsets.UTF_8),"HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal((flow+"\n"+payload).getBytes(StandardCharsets.UTF_8)));
        }catch(java.security.GeneralSecurityException e){throw new IllegalStateException("执行请求标识不可用",e);}
    }
    private static Object canonical(Object value){
        if(value instanceof Map<?,?> map){var result=new TreeMap<String,Object>();map.forEach((k,v)->result.put(String.valueOf(k),canonical(v)));return result;}
        if(value instanceof Collection<?> values)return values.stream().map(ExecutionQueueJournal::canonical).toList();
        return value;
    }
    /** A synchronous duplicate waits for the original stored result, never runs a second task. */
    public List<org.crawler.flow.model.CrawlerOutput> awaitResult(String id,java.util.function.BooleanSupplier cancelled){
        while(!cancelled.getAsBoolean()){
            var records=jdbc.queryForList("select status,output_count,error_message,trigger_type from sp_execution_record where id=?",id);
            if(records.isEmpty())throw new IllegalStateException("复用任务记录不存在："+id);
            var record=records.get(0);String state=Objects.toString(record.get("status"),"");
            if(!Set.of("QUEUED","RUNNING","PAUSED").contains(state)){
                if(!"SUCCESS".equals(state))throw new IllegalStateException("复用任务 "+id+" 状态 "+state+"，请查看运行记录："+Objects.toString(record.get("error_message"),""));
                if ("TEST".equals(record.get("trigger_type"))) {
                    var trials=jdbc.queryForList("select outputs_json from sp_trial_result where id=?",String.class,id);
                    if (!trials.isEmpty()) return TrialResultService.decode(trials.get(0));
                }
                var raw=jdbc.queryForList("select node_id,node_name,data_json from sp_execution_output where execution_id=? order by row_index,id",id);
                long expected=record.get("output_count") instanceof Number n?n.longValue():0;
                if(raw.size()!=expected)throw new IllegalStateException("复用任务 "+id+" 的结果未完整保存，请查看本次运行记录");
                var outputs=new ArrayList<org.crawler.flow.model.CrawlerOutput>();
                for(var row:raw){
                    var output=new org.crawler.flow.model.CrawlerOutput();output.setNodeId(Objects.toString(row.get("node_id"),null));output.setNodeName(Objects.toString(row.get("node_name"),null));
                    var data=JSON.parseObject(Objects.toString(row.get("data_json"),"{}"));if(data!=null)data.forEach(output::addOutput);outputs.add(output);
                }
                return outputs;
            }
            try{Thread.sleep(150);}catch(InterruptedException interrupted){Thread.currentThread().interrupt();throw new IllegalStateException("等待复用任务被中断，原任务未取消");}
        }
        throw new IllegalStateException("服务关闭，停止等待复用任务，原任务可在运行记录查看");
    }

    public boolean claim(String id){
        return jdbc.update("update sp_execution_queue set state='RUNNING',owner=?,lease_until=? where id=? and state='QUEUED'",owner,now()+120000,id)==1;
    }

    @Scheduled(initialDelay=30000,fixedDelay=20000)
    public void heartbeat(){
        if(!ready)return;
        long now=now();
        jdbc.update("update sp_execution_queue set lease_until=greatest(?,cast(unix_timestamp(current_timestamp(3))*1000 as signed)+120000) where owner=? and state in ('RUNNING','QUEUED') and lease_until>greatest(?,cast(unix_timestamp(current_timestamp(3))*1000 as signed))",now+120000,owner,now);
    }

    public void state(String id,String state){
        jdbc.update("update sp_execution_queue set state=? where id=? and owner=?",state,id,owner);
    }

    @Transactional
    public void complete(String id){
        int deleted=jdbc.update("delete from sp_execution_queue where id=? and (owner=? or (state='QUEUED' and owner is null))",id,owner);
        if(deleted>0)jdbc.update("delete from sp_execution_request where execution_id=?",id);
    }

    @Transactional
    public boolean cancelQueued(String id){
        int deleted=jdbc.update("delete from sp_execution_queue where id=? and state='QUEUED'",id);
        if(deleted>0)jdbc.update("delete from sp_execution_request where execution_id=?",id);
        return deleted==1;
    }

    public boolean prioritize(String id){
        return jdbc.update("update sp_execution_queue set priority=? where id=? and state='QUEUED'",-now(),id)==1;
    }

    public void releaseWaiting(){
        if(!ready)return;
        jdbc.update("update sp_execution_queue set lease_until=0 where owner=? and state='QUEUED'",owner);
    }

    public List<Map<String,Object>> metadata(){
        if(!ready)return List.of();
        return jdbc.queryForList("select q.id,q.flow_id,q.flow_name,coalesce(r.status,q.state) as state,q.trigger_type,q.queued_at,q.priority from sp_execution_queue q left join sp_execution_record r on r.id=q.id order by q.priority,q.queued_at,q.id limit 500");
    }

    public List<Map<String,Object>> recover(){
        long now=now();
        jdbc.update("""
            update sp_execution_record set status='FAILED',end_time=current_timestamp,
            error_message='服务重启或执行租约失效，请人工核对外部写入后再运行'
            where status in ('RUNNING','PAUSED','QUEUED') and id in
              (select id from sp_execution_queue where state='RUNNING' and lease_until<=?)
            """,now);
        jdbc.update("delete from sp_execution_queue where state='RUNNING' and lease_until<=?",now);
        // A key-free process never persists secrets. Such queued work cannot be replayed on another process.
        jdbc.update("""
            update sp_execution_record set status='FAILED',end_time=current_timestamp,
            error_message='排队参数未持久化或历史明文快照已停用，请配置持久密钥并人工重跑'
            where status='QUEUED' and id in (select id from sp_execution_queue
            where state='QUEUED' and coalesce(payload_protection,'LEGACY')<>'ENCRYPTED' and lease_until<=?)
            """,now);
        jdbc.update("delete from sp_execution_queue where state='QUEUED' and coalesce(payload_protection,'LEGACY')<>'ENCRYPTED' and lease_until<=?",now);
        var rows=jdbc.queryForList("""
            select q.* from sp_execution_queue q join sp_flow f on f.id=q.flow_id
            where q.state='QUEUED' and q.payload_protection='ENCRYPTED'
            and (q.owner=? or q.lease_until<=? or q.owner is null)
            order by q.priority,q.queued_at,q.id limit 64
            """,owner,now);
        var decoded=new ArrayList<Map<String,Object>>();int failures=0;
        for(var row:rows){
            if(!persistentPayloads())continue;
            try{
                var copy=new LinkedHashMap<>(row);
                copy.put("flow_xml",crypto.decrypt(String.valueOf(row.get("flow_xml"))));
                copy.put("variables_json",crypto.decrypt(String.valueOf(row.get("variables_json"))));
                decoded.add(copy);
            }catch(RuntimeException invalidKey){
                // Another instance may have a different key. Never discard its waiting task.
                failures++;

            }
        }
        decodeErrors=failures;
        return decoded;
    }
}
