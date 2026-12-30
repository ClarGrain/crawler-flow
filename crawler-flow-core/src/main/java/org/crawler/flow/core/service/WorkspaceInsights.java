package org.crawler.flow.core.service;

import com.alibaba.druid.pool.DruidDataSource;
import java.lang.management.ManagementFactory;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/** 运行质量使用平台现有评分公式。采样仅记录资源计数，不保存业务行或请求正文。 */
@Service
public class WorkspaceInsights {
    private final JdbcTemplate db;
    private final ExecutionQueueService queue;
    private final AtomicBoolean ready=new AtomicBoolean();

    public WorkspaceInsights(JdbcTemplate db,ExecutionQueueService queue){this.db=db;this.queue=queue;}

    @EventListener(ApplicationReadyEvent.class)
    public void start(){ready.set(true);sample();}

    @Scheduled(fixedDelay=60000,initialDelay=60000)
    public void sample(){
        if(!ready.get())return;
        var memory=ManagementFactory.getMemoryMXBean().getHeapMemoryUsage();
        Double cpu=null;
        if(ManagementFactory.getOperatingSystemMXBean() instanceof com.sun.management.OperatingSystemMXBean os){
            double load=os.getProcessCpuLoad();
            if(load>=0)cpu=load*100;
        }
        Integer connections=db.getDataSource() instanceof DruidDataSource ds ? ds.getActiveCount() : null;
        Double storage=null;
        try {
            storage=db.queryForObject("select sum(data_length+index_length)/1048576 from information_schema.tables where table_schema=database()",Double.class);
        } catch(org.springframework.dao.DataAccessException ignored){ /* 只读统计权限可选 */ }
        var state=queue.snapshot(id->true);
        long now=System.currentTimeMillis();
        db.update("""
             insert into sp_monitor_sample(sample_time,cpu_pct,used_mb,threads,connections,waiting,active_jobs,storage_mb)
             values(?,?,?,?,?,?,?,?)
             """,now,cpu,memory.getUsed()/1048576d,ManagementFactory.getThreadMXBean().getThreadCount(),connections,
             state.get("queued"),state.get("totalActive"),storage);
        db.update("delete from sp_monitor_sample where sample_time<?",now-Duration.ofDays(90).toMillis());
    }

    public List<Map<String,Object>> series(int hours){
        if(!Set.of(1,24,168,720,2160).contains(hours))throw new IllegalArgumentException("时间范围不支持");
        long bucket=Math.max(60000L,Duration.ofHours(hours).toMillis()/120);
        return db.queryForList("""
            select min(sample_time) as sampled,round(avg(cpu_pct),1) as cpu,round(avg(used_mb),1) as heap,
            round(avg(threads),1) as threads,round(avg(connections),1) as connections,max(waiting) as waiting,
            max(active_jobs) as active, round(max(storage_mb),1) as storage
            from sp_monitor_sample where sample_time>=? group by floor(sample_time/?) order by sampled
            """,System.currentTimeMillis()-Duration.ofHours(hours).toMillis(),bucket);
    }

    private static final class Summary {
        long runs,rows,score,duration,durationCount;
        String name,id,last;
        void add(String name,String id,String execution,int output,int quality,Number duration){
            this.name=name;this.id=id;this.last=execution;
            this.runs++;this.rows+=output;this.score+=quality;
            if(duration!=null){this.duration+=duration.longValue();durationCount++;}
        }
        Map<String,Object> json(){
            Map<String,Object> m=new LinkedHashMap<>();
            m.put("name",name);m.put("id",id);m.put("last",last);m.put("runs",runs);m.put("rows",rows);
            m.put("quality",runs==0?null:Math.round(score/(double)runs));
            m.put("duration",durationCount==0?null:Math.round(duration/(double)durationCount));
            return m;
        }
    }

    public Map<String,Object> insights(String tenant, int days,String flowId){
        if(!Set.of(7,14,30,90).contains(days))throw new IllegalArgumentException("请选择 7、14、30 或 90 天");
        ZoneId zone=ZoneId.systemDefault();
        LocalDate start=LocalDate.now(zone).minusDays(days-1);
        Map<String,Summary> flows=new LinkedHashMap<>();
        Map<LocalDate,Summary> dates=new LinkedHashMap<>();
        for(int i=0;i<days;i++)dates.put(start.plusDays(i),new Summary());
        String id=flowId==null?"":flowId;
        var from=Timestamp.from(start.atStartOfDay(zone).toInstant());
        var until=Timestamp.from(start.plusDays(days).atStartOfDay(zone).toInstant());
        db.query("""
            select r.id,r.flow_id,f.name,r.start_time,r.output_count,r.duration_ms,r.status,r.failure_category,r.quality_json
            from sp_execution_record r inner join sp_flow f on f.id=r.flow_id
            where coalesce(f.tenant_id,'default')=? and r.start_time>=? and r.start_time<? and (?='' or r.flow_id=?)
            and (coalesce(r.trigger_type,'')<>'TEST' or exists(select 1 from sp_trial_result t where t.id=r.id and t.status='FORMAL'))
            and r.status in ('SUCCESS','PARTIALLY_SUCCEEDED','FAILED') order by r.start_time,r.id
            """,rs->{
                var day=rs.getTimestamp("start_time").toLocalDateTime().toLocalDate();
                String flow=rs.getString("flow_id"),name=rs.getString("name"),execution=rs.getString("id");
                int output=rs.getInt("output_count");
                Number duration=(Number)rs.getObject("duration_ms");
                int score=((Number)PlatformService.scoreQuality(rs.getString("status"),rs.getString("failure_category"),
                        output,rs.getString("quality_json")).get("score")).intValue();
                flows.computeIfAbsent(flow,k->new Summary()).add(name,flow,execution,output,score,duration);
                dates.get(day).add(day.toString(),day.toString(),execution,output,score,duration);
            },tenant,from,until,id,id);
        List<Map<String,Object>> points=new ArrayList<>();
        dates.forEach((day,value)->{
            var point=value.json();
            point.put("date",day.toString());
            points.add(point);
        });
        return Map.of("days",points,"flows",flows.values().stream().map(Summary::json).toList());
    }
}
