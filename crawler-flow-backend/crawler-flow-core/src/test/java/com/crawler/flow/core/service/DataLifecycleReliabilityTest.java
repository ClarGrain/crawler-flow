package com.crawler.flow.core.service;

import static org.junit.jupiter.api.Assertions.*;
import java.util.*;
import java.sql.Timestamp;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

class DataLifecycleReliabilityTest {
    static class Database extends JdbcTemplate {
        Timestamp archiveWatermark;
        Date nextExport=new Date(System.currentTimeMillis()-10000);
        byte[] content;
        String archiveId,sha;
        boolean verified;
        int renewals;
        boolean loseRenewal;
        boolean claimAllowed=true,exportEnabled,corrupt;
        int archiveRows,claims;
        List<String> writes=new ArrayList<>();
        @Override public List<Map<String,Object>> queryForList(String sql,Object...args){
            if(sql.contains("select p.")){
                Map<String,Object> row=new HashMap<>();
                row.put("flow_id","flow");row.put("tenant_id","tenant");
                row.put("archive_enabled",exportEnabled?"0":"1");
                row.put("export_enabled",exportEnabled?"1":"0");
                row.put("retention_days",90);row.put("last_archive",archiveWatermark==null?null:archiveWatermark.toLocalDateTime());
                row.put("due_seconds",nextExport.getTime()/1000);
                row.put("export_cron","0 * * * * ?");row.put("export_format","xlsx");
                return List.of(row);
            }
            if(sql.contains("select id,row_count,sha256,content")&&verified)
                return List.of(Map.of("id",archiveId,"row_count",1L,"sha256",sha,"content",content));
            return List.of();
        }
        @Override public <T>List<T> queryForList(String sql,Class<T> type,Object...args){
            return sql.contains("for update")&&claimAllowed?List.of(type.cast("flow")):List.of();
        }
        @Override public int update(String sql,Object...args){
            writes.add(sql);
            if(sql.contains("set archive_claim=")||sql.contains("set export_claim=")){
                claims++;if(!claimAllowed)return 0;
            }
            if(sql.startsWith("insert into sp_dataset_archive")){archiveRows++;archiveId=(String)args[0];}
            if(sql.contains("set archive_lease_until=")){renewals++;if(loseRenewal&&renewals>1)return 0;}
            if(sql.contains("status='VERIFYING'"))sha=(String)args[1];
            if(sql.contains("status='DONE',error_message"))verified=true;
            for(Object arg:args)if(arg instanceof byte[] bytes)content=bytes;
            if(sql.contains("set last_archive="))archiveWatermark=(Timestamp)args[0];
            if(sql.contains("set next_export="))nextExport=(Date)args[0];
            return 1;
        }
        @Override public <T>T queryForObject(String sql,Class<T> type,Object...args){
            if(type==byte[].class){
                assertNull(archiveWatermark,"成功水位必须在回读校验之后更新");
                return type.cast(corrupt?new byte[]{0}:content);
            }
            return type.cast(1);
        }
    }
    static class Rows extends DataCenterService {
        int visits,failures;
        Rows(Database db){super(db);}
        @Override public void guard(String tenant,String flow){}
        @Override public long visitBefore(String tenant,String flow,Timestamp cutoff,java.util.function.Consumer<Map<String,Object>> consumer){
            visits++;
            if(failures-->0)throw new IllegalStateException("模拟归档读取失败");
            consumer.accept(Map.of("row","kept"));return 1;
        }
    }
    static class Exports extends ExportTaskService {
        boolean fail=true;
        int calls;
        Exports(){super(null,null);}
        @Override public Map<String,Object> submitScoped(String tenant,String execution,String flow,String format,String query,List<String> columns){
            calls++;if(fail)throw new IllegalStateException("模拟导出入队失败");
            return Map.of("id","job");
        }
    }
    @Test void failedArchiveDoesNotAdvanceItsWatermark(){
        Database db=new Database();Rows rows=new Rows(db);rows.failures=1;
        new DataLifecycleService(db,rows,null).due();
        assertNull(db.archiveWatermark);assertEquals(1,rows.visits);
    }
    @Test void readBackMustVerifyBeforeSuccessWatermarkMoves(){
        Database db=new Database();Rows rows=new Rows(db);
        new DataLifecycleService(db,rows,null).due();
        assertNotNull(db.archiveWatermark);assertEquals(1,rows.visits);
    }
    @Test void lostClaimCannotStartAnotherArchive(){
        Database db=new Database();db.claimAllowed=false;Rows rows=new Rows(db);
        new DataLifecycleService(db,rows,null).due();
        assertEquals(0,rows.visits);assertEquals(0,db.archiveRows);
    }
    @Test void corruptArchiveDoesNotAdvanceSuccessWatermark(){
        Database db=new Database();db.corrupt=true;Rows rows=new Rows(db);
        new DataLifecycleService(db,rows,null).due();
        assertNull(db.archiveWatermark);
    }
    @Test void manualArchiveNeverDeletesSourceOutputs(){
        Database db=new Database();Rows rows=new Rows(db);
        assertEquals(true,new DataLifecycleService(db,rows,null).archiveNow("tenant","flow",90).get("sourcePreserved"));
        assertFalse(db.writes.stream().anyMatch(sql->sql.toLowerCase(Locale.ROOT).contains("delete from sp_execution_output")));
    }
    @Test void failedArchiveCanRetryTheSameCutoffWithoutLosingSource(){
        Database db=new Database();Rows rows=new Rows(db);rows.failures=1;
        var clock=java.time.Clock.fixed(java.time.Instant.parse("2026-12-01T10:00:00Z"),java.time.ZoneOffset.UTC);
        var service=new DataLifecycleService(db,rows,null,clock);
        service.due();assertNull(db.archiveWatermark);
        service.due();assertEquals(2,rows.visits);assertEquals(Timestamp.from(java.time.Instant.parse("2026-09-02T00:00:00Z")),db.archiveWatermark);
    }
    @Test void lostLeaseStopsPublicationAndKeepsWatermark(){
        Database db=new Database();db.loseRenewal=true;Rows rows=new Rows(db);
        new DataLifecycleService(db,rows,null).due();
        assertNull(db.archiveWatermark);assertFalse(db.verified);
    }
    @Test void verifiedContentIsReusedAfterInterruptedWatermarkCompletion(){
        Database db=new Database();Rows rows=new Rows(db);var service=new DataLifecycleService(db,rows,null);
        service.archiveNow("tenant","flow",90);
        db.archiveWatermark=null;
        var recovered=service.archiveNow("tenant","flow",90);
        assertEquals(true,recovered.get("reused"));assertEquals(1,rows.visits);assertEquals(1,db.archiveRows);
        assertNotNull(db.archiveWatermark);
    }
    @Test void exportSubmissionAndScheduleAdvanceRunInsideOneTransaction()throws Exception{
        Database db=new Database();db.exportEnabled=true;
        var active=new java.util.concurrent.atomic.AtomicBoolean();
        var committed=new java.util.concurrent.atomic.AtomicBoolean();
        var manager=new org.springframework.transaction.PlatformTransactionManager(){
            public org.springframework.transaction.TransactionStatus getTransaction(org.springframework.transaction.TransactionDefinition definition){
                active.set(true);return new org.springframework.transaction.support.SimpleTransactionStatus();
            }
            public void commit(org.springframework.transaction.TransactionStatus status){active.set(false);committed.set(true);}
            public void rollback(org.springframework.transaction.TransactionStatus status){active.set(false);}
        };
        var exports=new Exports(){
            @Override public Map<String,Object> submitScoped(String tenant,String execution,String flow,String format,String query,List<String> columns){
                assertTrue(active.get());return Map.of("id","accepted");
            }
        };
        var service=new DataLifecycleService(db,new Rows(db),exports);
        var field=DataLifecycleService.class.getDeclaredField("transactions");field.setAccessible(true);field.set(service,manager);
        Date previous=db.nextExport;service.due();
        assertTrue(committed.get());assertTrue(db.nextExport.after(previous));assertFalse(active.get());
    }
    @Test void failedExportAcceptanceLeavesOriginalDueTime(){
        Database db=new Database();db.exportEnabled=true;Rows rows=new Rows(db);
        Date before=db.nextExport;Exports exports=new Exports();
        new DataLifecycleService(db,rows,exports).due();
        assertEquals(before,db.nextExport);assertEquals(1,exports.calls);
    }
}
