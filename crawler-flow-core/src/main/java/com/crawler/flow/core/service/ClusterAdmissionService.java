package com.crawler.flow.core.service;

import java.sql.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;
import javax.sql.DataSource;
import jakarta.annotation.PreDestroy;
import com.crawler.flow.core.Crawler;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.*;
import org.springframework.boot.*;
import org.springframework.core.annotation.Order;
import org.springframework.context.annotation.Lazy;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * A database mutex serializes slot allocation across JVMs.
 * An expired slot is never renewed or used to replay a started execution.
 */
@Service
@Order(4)
public class ClusterAdmissionService implements ApplicationRunner {
    public static final long LEASE_MS=120_000L;
    private final JdbcTemplate jdbc;
    private final ObjectProvider<Crawler> engines;
    private final String owner=UUID.randomUUID().toString();
    private final int configuredLimit;
    private final Map<String,Lease> local=new ConcurrentHashMap<>();
    private volatile boolean ready,closed;

    public ClusterAdmissionService(JdbcTemplate jdbc,@Lazy ObjectProvider<Crawler> engines,
            @Value("${crawler.execution.max-concurrent:4}") int configuredLimit){
        this.jdbc=jdbc;this.engines=engines;
        this.configuredLimit=Math.max(1,Math.min(32,configuredLimit));
    }

    @Override public void run(ApplicationArguments args){
        jdbc.execute("""
            create table if not exists sp_execution_admission (
              id varchar(64) primary key, owner varchar(64), max_concurrent int,
              lease_until bigint, execution_id varchar(32), requested_action varchar(12)
            )
            """);
        String checkColumn="select count(*) from information_schema.columns where table_schema=database() "
                +"and table_name='sp_execution_admission' and column_name='requested_action'";
        if (jdbc.queryForObject(checkColumn,Long.class)==0) {
            try {
                jdbc.execute("alter table sp_execution_admission add column requested_action varchar(12)");
            } catch (org.springframework.jdbc.BadSqlGrammarException e) {
                if(jdbc.queryForObject(checkColumn,Long.class)==0)throw e;
            }
        }
        try{jdbc.update("insert into sp_execution_admission(id,lease_until) values('global',0)");}
        catch(org.springframework.dao.DuplicateKeyException exists){ /* shared mutex already exists */ }
        jdbc.update("insert into sp_execution_admission(id,owner,max_concurrent,lease_until) values(?,?,?,?)",
            "n:"+owner,owner,configuredLimit,now()+LEASE_MS);
        ready=true;
    }

    private long now(){return jdbc.queryForObject("select cast(unix_timestamp(current_timestamp(3))*1000 as signed)",Long.class);}

    public final class Lease implements AutoCloseable {
        private final String id;
        private volatile boolean valid=true;
        private volatile String executionId;
        Lease(String id){this.id=id;}
        public String id(){return id;}
        public boolean valid(){return valid;}
        public void attach(String execution){
            if(execution==null)return;
            if(!valid)throw new IllegalStateException("集群执行租约已经失效");
            executionId=execution;
            int updated=jdbc.update("update sp_execution_admission set execution_id=? where id=? and owner=? and lease_until>greatest(?,cast(unix_timestamp(current_timestamp(3))*1000 as signed))",
                execution,id,owner,now());
            if(updated!=1){lost();throw new IllegalStateException("集群执行租约失效，任务未继续");}
        }
        void lost(){
            if(!valid)return;
            valid=false;local.remove(id);
            if(executionId!=null)engines.getObject().cancelExecution(executionId);
        }
        @Override public void close(){
            valid=false;local.remove(id);
            jdbc.update("delete from sp_execution_admission where id=? and owner=?",id,owner);
        }
    }

    public Lease acquire(BooleanSupplier cancelled) {
        if(!ready)throw new IllegalStateException("集群并发服务尚未就绪");
        heartbeat();
        while(!closed&&!cancelled.getAsBoolean()){
            String id=tryAcquire();
            if(id!=null){Lease lease=new Lease(id);local.put(id,lease);return lease;}
            try{Thread.sleep(150);}catch(InterruptedException e){Thread.currentThread().interrupt();throw new IllegalStateException("等待集群执行名额被中断");}
        }
        throw new java.util.concurrent.CancellationException("执行等待已取消");
    }

    String tryAcquire(){
        DataSource ds=Objects.requireNonNull(jdbc.getDataSource());
        try(Connection c=ds.getConnection()){
            boolean original=c.getAutoCommit();c.setAutoCommit(false);
            try{
                try(PreparedStatement s=c.prepareStatement("select id from sp_execution_admission where id='global' for update");ResultSet r=s.executeQuery()){
                    if(!r.next())throw new IllegalStateException("集群并发锁尚未初始化");
                }
                long now;
                try(PreparedStatement s=c.prepareStatement("select cast(unix_timestamp(current_timestamp(3))*1000 as signed)");ResultSet r=s.executeQuery()){r.next();now=r.getLong(1);}
                try(PreparedStatement s=c.prepareStatement("update sp_execution_record set status='FAILED',end_time=current_timestamp,error_message='集群执行租约过期，需人工核对外部写入后再运行' where status in ('QUEUED','RUNNING','PAUSED') and id in (select execution_id from sp_execution_admission where id like 'r:%' and lease_until<=?)")){
                    s.setLong(1,now);s.executeUpdate();
                }
                try(PreparedStatement s=c.prepareStatement("delete from sp_execution_admission where id<>'global' and lease_until<=?")){s.setLong(1,now);s.executeUpdate();}
                try(PreparedStatement s=c.prepareStatement("insert into sp_execution_admission(id,owner,max_concurrent,lease_until) values(?,?,?,?) on duplicate key update max_concurrent=values(max_concurrent),lease_until=values(lease_until)")){
                    s.setString(1,"n:"+owner);s.setString(2,owner);s.setInt(3,configuredLimit);s.setLong(4,now+LEASE_MS);s.executeUpdate();
                }
                // All live instances register their local limit. The smallest is the shared cluster cap.
                int max=configuredLimit,used;
                try(PreparedStatement s=c.prepareStatement("select min(max_concurrent) from sp_execution_admission where max_concurrent is not null and lease_until>?")){
                    s.setLong(1,now);try(ResultSet r=s.executeQuery()){r.next();int n=r.getInt(1);if(!r.wasNull())max=Math.min(max,n);}
                }
                try(PreparedStatement s=c.prepareStatement("select count(*) from sp_execution_admission where id like 'r:%' and lease_until>?")){
                    s.setLong(1,now);try(ResultSet r=s.executeQuery()){r.next();used=r.getInt(1);}
                }
                if(used>=max){c.commit();c.setAutoCommit(original);return null;}
                String id="r:"+UUID.randomUUID();
                try(PreparedStatement s=c.prepareStatement("insert into sp_execution_admission(id,owner,lease_until) values(?,?,?)")){
                    s.setString(1,id);s.setString(2,owner);s.setLong(3,now+LEASE_MS);s.executeUpdate();
                }
                c.commit();c.setAutoCommit(original);return id;
            }catch(Exception e){c.rollback();if(e instanceof RuntimeException r)throw r;throw new IllegalStateException("集群执行名额分配失败",e);}
        }catch(SQLException e){throw new IllegalStateException("集群执行名额数据库不可用",e);}
    }

    @Scheduled(initialDelay=30000,fixedDelay=20000)
    public synchronized void heartbeat(){
        if(!ready||closed)return;
        try{
            long now=now();
            int node=jdbc.update("update sp_execution_admission set lease_until=greatest(?,cast(unix_timestamp(current_timestamp(3))*1000 as signed)+120000) where id=? and owner=? and lease_until>greatest(?,cast(unix_timestamp(current_timestamp(3))*1000 as signed))",now+LEASE_MS,"n:"+owner,owner,now);
            if(node!=1){
                local.values().forEach(Lease::lost);
                // Expired node registration is replaced only after its old slots are cancelled.
                jdbc.update("delete from sp_execution_admission where id=? and owner=?","n:"+owner,owner);
                jdbc.update("insert into sp_execution_admission(id,owner,max_concurrent,lease_until) values(?,?,?,?)","n:"+owner,owner,configuredLimit,now+LEASE_MS);
            }
            for(Lease lease:new ArrayList<>(local.values())){
                if(jdbc.update("update sp_execution_admission set lease_until=greatest(?,cast(unix_timestamp(current_timestamp(3))*1000 as signed)+120000) where id=? and owner=? and lease_until>greatest(?,cast(unix_timestamp(current_timestamp(3))*1000 as signed))",now+LEASE_MS,lease.id,owner,now)!=1)lease.lost();
            }
            // Reap even if no new admission arrives.
            jdbc.update("update sp_execution_record set status='FAILED',end_time=current_timestamp,error_message='集群执行租约过期，需人工核对外部写入后再运行' where status in ('QUEUED','RUNNING','PAUSED') and id in (select execution_id from sp_execution_admission where id like 'r:%' and lease_until<=?)",now);
            jdbc.update("delete from sp_execution_admission where id<>'global' and lease_until<=?",now);
        }catch(RuntimeException unavailable){local.values().forEach(Lease::lost);}
    }

    public boolean command(String executionId,String action){
        if(!ready||!Set.of("pause","unpause","cancel").contains(action))return false;
        return jdbc.update("update sp_execution_admission set requested_action=? where execution_id=? and id like 'r:%' and lease_until>? and (requested_action is null or requested_action<>'cancel')",action,executionId,now())>0;
    }

    @Scheduled(initialDelay=2000,fixedDelay=1000)
    public void commands(){
        if(!ready||closed)return;
        for(var row:jdbc.queryForList("select id,execution_id,requested_action from sp_execution_admission where owner=? and id like 'r:%' and requested_action is not null and lease_until>?",owner,now())){
            String execution=String.valueOf(row.get("execution_id")),action=String.valueOf(row.get("requested_action"));
            Crawler engine=engines.getObject();
            boolean accepted=switch(action){
                case "cancel" -> engine.cancelExecution(execution);
                case "pause" -> engine.pauseExecution(execution);
                case "unpause" -> engine.unpauseExecution(execution);
                default -> false;
            };
            if(accepted)jdbc.update("update sp_execution_admission set requested_action=null where id=? and owner=? and requested_action=?",row.get("id"),owner,action);
        }
    }

    public Map<String,Object> snapshot(){
        if(!ready)return Map.of("enabled",false);
        long now=now();
        Integer cap=jdbc.queryForObject("select min(max_concurrent) from sp_execution_admission where max_concurrent is not null and lease_until>?",Integer.class,now);
        Long active=jdbc.queryForObject("select count(*) from sp_execution_admission where id like 'r:%' and lease_until>?",Long.class,now);
        return Map.of("enabled",true,"limit",cap==null?configuredLimit:cap,"active",active,"leaseMs",LEASE_MS);
    }

    @PreDestroy public void close(){
        closed=true;
        // Do not release running slots early. Cancellation is cooperative and leases expire if a worker cannot stop.
        local.values().forEach(Lease::lost);
        jdbc.update("delete from sp_execution_admission where id=? and owner=?","n:"+owner,owner);
    }
}
