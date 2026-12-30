package org.crawler.flow.core.service;

import com.alibaba.fastjson2.JSON;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.util.*;
import java.util.zip.GZIPOutputStream;
import org.quartz.CronExpression;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/** Explicit opt-in schedules. Archival is verified and never removes source outputs. */
@Service
public class DataLifecycleService {
    private final JdbcTemplate jdbc;
    private final DataCenterService data;
    private final ExportTaskService exports;
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    private org.springframework.transaction.PlatformTransactionManager transactions;
    private final java.time.Clock clock;
    @org.springframework.beans.factory.annotation.Value("${crawler.output.persist-max-rows:10000}") private int globalPersistRows=10000;
    @org.springframework.beans.factory.annotation.Autowired
    public DataLifecycleService(JdbcTemplate jdbc,DataCenterService data,ExportTaskService exports){
        this(jdbc,data,exports,java.time.Clock.systemDefaultZone());
    }
    DataLifecycleService(JdbcTemplate jdbc,DataCenterService data,ExportTaskService exports,java.time.Clock clock){
        this.jdbc=jdbc;this.data=data;this.exports=exports;this.clock=clock;
    }
    public Map<String,Object> policy(String tenant,String flow){
        data.guard(tenant,flow);
        var rows=jdbc.queryForList("select export_cron,export_format,export_enabled,next_export,last_export,archive_enabled,retention_days,persist_rows,last_archive,last_error,last_attempt,export_lease_until,archive_lease_until from sp_dataset_policy where flow_id=? and tenant_id=?",flow,tenant);
        var result=new LinkedHashMap<String,Object>();
        if(rows.isEmpty())result.putAll(Map.of("export_enabled","0","archive_enabled","0","retention_days",90,"persist_rows",0));else result.putAll(rows.get(0));
        result.put("globalPersistRows",globalPersistRows>0?globalPersistRows:10000);return result;
    }
    public Map<String,Object> save(String tenant,String flow,Map<String,Object> body){
        data.guard(tenant,flow);
        boolean export=Boolean.TRUE.equals(body.get("exportEnabled")),archive=Boolean.TRUE.equals(body.get("archiveEnabled"));
        String cron=Objects.toString(body.get("cron"),"").trim(),format=Objects.toString(body.get("format"),"xlsx");
        if(!Set.of("csv","json","jsonl","xlsx").contains(format))throw new IllegalArgumentException("不支持的导出格式");
        int days;try{days=Integer.parseInt(Objects.toString(body.get("retentionDays"),"90"));}catch(Exception e){throw new IllegalArgumentException("保留期必须是整数");}
        if(days<1||days>36500)throw new IllegalArgumentException("保留期必须为 1–36500 天");
        int cap=globalPersistRows>0?globalPersistRows:10000,persist;
        try{persist=Integer.parseInt(Objects.toString(body.get("persistRows"),"0"));}catch(Exception e){throw new IllegalArgumentException("单次保存上限必须是整数");}
        if(persist<0||persist>cap)throw new IllegalArgumentException("单次保存上限需为 0（沿用全局）或 1–"+cap);
        Date next=null;
        if(export){
            try{var expression=new CronExpression(cron);next=expression.getNextValidTimeAfter(new Date());if(next==null)throw new IllegalArgumentException("计划没有下次执行时间");}
            catch(java.text.ParseException e){throw new IllegalArgumentException("Cron 表达式无效");}
        }
        jdbc.update("insert into sp_dataset_policy(flow_id,tenant_id,export_cron,export_format,export_enabled,next_export,archive_enabled,retention_days,persist_rows) values(?,?,?,?,?,?,?,?,?) on duplicate key update export_cron=values(export_cron),export_format=values(export_format),export_enabled=values(export_enabled),next_export=values(next_export),archive_enabled=values(archive_enabled),retention_days=values(retention_days),persist_rows=values(persist_rows),last_error=null,archive_claim=null,archive_lease_until=null,export_claim=null,export_lease_until=null,last_attempt=null",flow,tenant,cron,format,export?"1":"0",next,archive?"1":"0",days,persist);
        return policy(tenant,flow);
    }
    public List<Map<String,Object>> archives(String tenant,String flow){
        data.guard(tenant,flow);
        return jdbc.queryForList("select id,cutoff,row_count,status,sha256,create_date,error_message,length(content) bytes from sp_dataset_archive where flow_id=? and tenant_id=? order by create_date desc limit 200",flow,tenant);
    }
    public byte[] download(String tenant,String id){
        var rows=jdbc.queryForList("select content,sha256 from sp_dataset_archive where id=? and tenant_id=? and status='DONE'",id,tenant);
        if(rows.isEmpty())throw new IllegalArgumentException("归档不存在或未完成");
        byte[] bytes=(byte[])rows.get(0).get("content");
        if(!Objects.equals(rows.get(0).get("sha256"),digest(bytes)))throw new IllegalStateException("归档校验失败，请勿使用该文件");
        return bytes;
    }
    @Scheduled(initialDelay=90000,fixedDelay=60000)
    public synchronized void due(){
        Date now=new Date(clock.millis());
        // Keep successful cutoffs separate from claims. Idle completed archives cannot occupy the first page.
        var midnight=Timestamp.from(java.time.LocalDate.now(clock).atStartOfDay(clock.getZone()).toInstant());
        for(var rule:jdbc.queryForList("""
                select p.*,unix_timestamp(p.next_export) as due_seconds from sp_dataset_policy p
                join sp_flow f on f.id=p.flow_id and coalesce(f.tenant_id,'default')=p.tenant_id
                where (p.export_enabled='1' and p.next_export<=?
                       and (p.export_lease_until is null or p.export_lease_until<=current_timestamp(3))) or
                      (p.archive_enabled='1' and (p.last_archive is null or p.last_archive<date_sub(?,interval p.retention_days day))
                       and (p.archive_lease_until is null or p.archive_lease_until<=current_timestamp(3)))
                order by coalesce(p.last_attempt,'1970-01-01'),p.next_export,p.flow_id limit 50
                """,now,midnight)){
            String flow=String.valueOf(rule.get("flow_id")),tenant=String.valueOf(rule.get("tenant_id"));
            if("1".equals(rule.get("export_enabled"))&&rule.get("due_seconds") instanceof Number seconds&&seconds.longValue()*1000<=now.getTime())
                scheduledExport(tenant,flow,rule,Timestamp.from(java.time.Instant.ofEpochSecond(seconds.longValue())),now);
            if("1".equals(rule.get("archive_enabled"))){
                int days=((Number)rule.get("retention_days")).intValue();
                Timestamp cutoff=cutoff(days);
                scheduledArchive(tenant,flow,days,cutoff);
            }
        }
    }

    private Timestamp cutoff(int days){
        return Timestamp.from(java.time.LocalDate.now(clock).minusDays(days).atStartOfDay(clock.getZone()).toInstant());
    }

    private void scheduledExport(String tenant,String flow,Map<String,Object> rule,Timestamp due,Date now){
        String owner=UUID.randomUUID().toString();
        int claimed=jdbc.update("""
                update sp_dataset_policy set export_claim=?,export_lease_until=date_add(current_timestamp(3),interval 5 minute),
                last_attempt=current_timestamp(3)
                where flow_id=? and tenant_id=? and export_enabled='1' and next_export=?
                and (export_lease_until is null or export_lease_until<=current_timestamp(3))
                """,owner,flow,tenant,due);
        if(claimed!=1)return;
        try{
            Date next=new CronExpression(String.valueOf(rule.get("export_cron"))).getNextValidTimeAfter(now);
            Runnable commit=()->{
                // Scoped export insertion and schedule advancement join one DB transaction. The export
                // worker is scheduled by ExportTaskService.afterCommit, never before this commit.
                var locked=jdbc.queryForList("""
                    select flow_id from sp_dataset_policy where flow_id=? and tenant_id=? and export_claim=?
                    and export_lease_until>current_timestamp(3) and next_export=? for update
                    """,String.class,flow,tenant,owner,due);
                if(locked.isEmpty())throw new IllegalStateException("导出领取已失效，请重新调度");
                exports.submitScoped(tenant,null,flow,String.valueOf(rule.get("export_format")),"",null);
                if(jdbc.update("""
                    update sp_dataset_policy set next_export=?,last_export=?,last_error=null,
                    export_claim=null,export_lease_until=null
                    where flow_id=? and tenant_id=? and export_claim=? and next_export=?
                    """,next,now,flow,tenant,owner,due)!=1)throw new IllegalStateException("导出计划已变化，已取消本次提交");
            };
            if(transactions!=null)new org.springframework.transaction.support.TransactionTemplate(transactions).executeWithoutResult(status->commit.run());
            else if(jdbc.getDataSource()!=null)throw new IllegalStateException("未配置事务管理器，未提交导出");
            else commit.run(); // Direct, in-memory test construction has no datasource or transaction manager.
        }catch(Exception failure){release("export",tenant,flow,owner,"导出提交失败："+abbreviate(failure.getMessage()));}
    }

    private String claimArchive(String tenant,String flow,Timestamp cutoff,boolean scheduled,int days){
        String owner=UUID.randomUUID().toString();
        String extra=scheduled?" and archive_enabled='1' and retention_days=? and (last_archive is null or last_archive<?)":"";
        List<Object> values=new ArrayList<>(List.of(owner,flow,tenant));
        if(scheduled){values.add(days);values.add(cutoff);}
        int claimed=jdbc.update("""
                update sp_dataset_policy set archive_claim=?,archive_lease_until=date_add(current_timestamp(3),interval 5 minute),
                last_attempt=current_timestamp(3)
                where flow_id=? and tenant_id=?
                and (archive_lease_until is null or archive_lease_until<=current_timestamp(3))
                """+extra,values.toArray());
        return claimed==1?owner:null;
    }

    private void scheduledArchive(String tenant,String flow,int days,Timestamp cutoff){
        String owner=claimArchive(tenant,flow,cutoff,true,days);
        if(owner==null)return;
        try{
            archive(tenant,flow,cutoff,owner);
            completeArchive(tenant,flow,cutoff,owner);
        }catch(Exception failure){release("archive",tenant,flow,owner,"归档失败："+abbreviate(failure.getMessage()));}
    }

    private void renewArchive(String tenant,String flow,String owner){
        if(transactions==null) {
            if(jdbc.getDataSource()!=null)throw new IllegalStateException("归档续期缺少事务管理器");
            renewClaim(tenant,flow,owner);
            return;
        }
        // visitBefore 的只读快照可能持续数分钟，续期必须用独立写事务立即提交。
        var write=new org.springframework.transaction.support.TransactionTemplate(transactions);
        write.setPropagationBehavior(org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        write.executeWithoutResult(status->renewClaim(tenant,flow,owner));
    }

    private void renewClaim(String tenant,String flow,String owner){
        if(jdbc.update("""
                update sp_dataset_policy set archive_lease_until=date_add(current_timestamp(3),interval 5 minute)
                where flow_id=? and tenant_id=? and archive_claim=? and archive_lease_until>current_timestamp(3)
                """,flow,tenant,owner)!=1)throw new IllegalStateException("归档领取已失效，原数据保持不变");
    }

    private void completeArchive(String tenant,String flow,Timestamp cutoff,String owner){
        if(jdbc.update("""
                update sp_dataset_policy set last_archive=case when last_archive is null or last_archive<? then ? else last_archive end,
                last_error=null,archive_claim=null,archive_lease_until=null
                where flow_id=? and tenant_id=? and archive_claim=? and archive_lease_until>current_timestamp(3)
                """,cutoff,cutoff,flow,tenant,owner)!=1)throw new IllegalStateException("归档已校验，但领取失效，等待下次复用备份推进水位");
    }

    private void release(String kind,String tenant,String flow,String owner,String error){
        // kind is an internal literal, never request input. Retrying keeps the original due time/cutoff.
        String prefix="archive".equals(kind)?"archive":"export";
        jdbc.update("update sp_dataset_policy set "+prefix+"_claim=null,"+prefix
                +"_lease_until=date_add(current_timestamp(3),interval 1 minute),last_error=? where flow_id=? and tenant_id=? and "+prefix+"_claim=?",
                error,flow,tenant,owner);
    }

    public synchronized Map<String,Object> archiveNow(String tenant,String flow,int days){
        data.guard(tenant,flow);if(days<1||days>36500)throw new IllegalArgumentException("保留天数无效");
        // A manual archive may be the first operation for this flow.
        jdbc.update("insert into sp_dataset_policy(flow_id,tenant_id) values(?,?) on duplicate key update flow_id=values(flow_id)",flow,tenant);
        Timestamp cutoff=cutoff(days);
        String owner=claimArchive(tenant,flow,cutoff,false,days);
        if(owner==null)throw new IllegalArgumentException("此流程正在归档或等待重试，请稍后再试");
        try{
            Map<String,Object> result=archive(tenant,flow,cutoff,owner);
            completeArchive(tenant,flow,cutoff,owner);
            return result;
        }catch(RuntimeException failure){
            release("archive",tenant,flow,owner,"归档失败："+abbreviate(failure.getMessage()));
            throw failure;
        }
    }

    private Map<String,Object> archive(String tenant,String flow,Timestamp cutoff,String owner){
        renewArchive(tenant,flow,owner);
        // Recover a crash after verified content was saved but before the policy watermark advanced.
        for(var old:jdbc.queryForList("""
                select id,row_count,sha256,content from sp_dataset_archive
                where flow_id=? and tenant_id=? and cutoff=? and status='DONE' order by create_date desc limit 1
                """,flow,tenant,cutoff)){
            byte[] content=(byte[])old.get("content");
            if(content!=null&&Objects.equals(old.get("sha256"),digest(content)))
                return Map.of("id",old.get("id"),"status","DONE","rows",old.get("row_count"),"sha256",old.get("sha256"),"sourcePreserved",true,"reused",true);
            jdbc.update("update sp_dataset_archive set status='FAILED',error_message='回读校验失败，将重新归档' where id=?",old.get("id"));
        }
        String id=UUID.randomUUID().toString().replace("-","");
        jdbc.update("insert into sp_dataset_archive(id,flow_id,tenant_id,cutoff,status,create_date) values(?,?,?,?,'RUNNING',current_timestamp)",id,flow,tenant,cutoff);
        try(var bytes=new ByteArrayOutputStream()){
            long[] rawBytes={0},lastRenew={System.nanoTime()};long count;
            try(var gzip=new GZIPOutputStream(bytes)){
                count=data.visitBefore(tenant,flow,cutoff,row->{
                    if(System.nanoTime()-lastRenew[0]>=java.util.concurrent.TimeUnit.SECONDS.toNanos(10)){
                        renewArchive(tenant,flow,owner);lastRenew[0]=System.nanoTime();
                    }
                    byte[] line=(JSON.toJSONString(row)+"\n").getBytes(StandardCharsets.UTF_8);
                    rawBytes[0]+=line.length;
                    if(rawBytes[0]>64L*1024*1024)throw new IllegalArgumentException("本次归档超过 64MB，请缩小单流程历史范围；原数据未删除");
                    try{gzip.write(line);}catch(IOException e){throw new java.io.UncheckedIOException(e);}
                });
            }
            renewArchive(tenant,flow,owner);
            byte[] content=bytes.toByteArray();String hash=digest(content);
            jdbc.update("update sp_dataset_archive set status='VERIFYING',row_count=?,sha256=?,content=? where id=?",count,hash,content,id);
            byte[] saved=jdbc.queryForObject("select content from sp_dataset_archive where id=?",byte[].class,id);
            if(saved==null||!hash.equals(digest(saved)))throw new IllegalStateException("归档回读校验失败，原数据保留");
            renewArchive(tenant,flow,owner);
            jdbc.update("update sp_dataset_archive set status='DONE',error_message=null where id=?",id);
            return Map.of("id",id,"status","DONE","rows",count,"sha256",hash,"sourcePreserved",true);
        }catch(Exception e){
            jdbc.update("update sp_dataset_archive set status='FAILED',error_message=? where id=?",abbreviate(e.getMessage()),id);
            throw new IllegalStateException("归档失败，原数据保留："+abbreviate(e.getMessage()));
        }
    }
    private static String digest(byte[] bytes){try{return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(bytes));}catch(java.security.NoSuchAlgorithmException e){throw new IllegalStateException(e);}}
    private static String abbreviate(String value){return value==null?"处理失败":value.substring(0,Math.min(500,value.length()));}
}
