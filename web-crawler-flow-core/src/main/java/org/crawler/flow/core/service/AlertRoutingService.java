package org.crawler.flow.core.service;

import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AlertRoutingService {
    private final JdbcTemplate db;
    private final FlowScheduleService schedules;
    private final WorkspacePolicy policy;
    private final boolean schedulerEnabled;

    public AlertRoutingService(JdbcTemplate db, FlowScheduleService schedules,WorkspacePolicy policy,
                               @Value("${crawler.job.enable:true}") boolean enabled){
        this.db=db;this.schedules=schedules;this.policy=policy;this.schedulerEnabled=enabled;
    }

    public List<String> members(String tenant){
        return db.queryForList("""
            select username from sp_user where coalesce(tenant_id,'default')=?
            and enabled='1' and role in ('operator','editor','admin') order by username
            """,String.class,tenant);
    }
    public List<Map<String,Object>> routing(String tenant){
        return db.queryForList("""
            select f.id,f.name,r.assignee,coalesce(r.grace_minutes,0) as grace,r.last_checked
            from sp_flow f left join sp_alert_routing r on r.flow_id=f.id and r.tenant_id=?
            where coalesce(f.tenant_id,'default')=? order by f.name
            """,tenant,tenant);
    }
    public List<Map<String,Object>> owners(String tenant,List<String> ids){
        if(ids==null||ids.isEmpty())return List.of();
        if(ids.size()>200)throw new IllegalArgumentException("单页最多 200 条");
        List<Object> params=new ArrayList<>(List.of(tenant));
        params.addAll(ids);
        return db.queryForList("select alert_id,assignee,assigned_at,assigned_by from sp_alert_owner where tenant_id=? and alert_id in ("
                +String.join(",",Collections.nCopies(ids.size(),"?"))+")",params.toArray());
    }

    @Transactional
    public void configure(String tenant,String flow,String actor,String assignee,int grace){
        if(grace<0||grace>1440)throw new IllegalArgumentException("宽限时间须在 0–1440 分钟内");
        if(!assignee.isBlank()&&!members(tenant).contains(assignee))throw new IllegalArgumentException("负责人不可用");
        var flows=db.queryForList("select id from sp_flow where id=? and coalesce(tenant_id,'default')=? for update",String.class,flow,tenant);
        if(flows.isEmpty())throw new IllegalArgumentException("流程不存在");
        var old=db.queryForList("select assignee,grace_minutes from sp_alert_routing where tenant_id=? and flow_id=?",tenant,flow);
        if(old.isEmpty()){
            db.update("insert into sp_alert_routing(tenant_id,flow_id,assignee,grace_minutes,last_checked,updated_at) values(?,?,?,?,now(),now())",
                    tenant,flow,assignee,grace);
        }else{
            db.update("update sp_alert_routing set assignee=?,grace_minutes=?,last_checked=now(),updated_at=now() where tenant_id=? and flow_id=?",
                    assignee,grace,tenant,flow);
        }
        var prev=old.isEmpty()?Map.of():old.get(0);
        policy.change(tenant,actor,"告警路由",flow,Map.of("负责人",Arrays.asList(prev.get("assignee"),assignee),
                "宽限分钟",Arrays.asList(prev.get("grace_minutes"),grace)));
    }

    @Transactional
    public void assign(String tenant,String actor,String id,String assignee){
        if(!members(tenant).contains(assignee))throw new IllegalArgumentException("请选择本租户的可用成员");
        var current=db.queryForList("""
            select a.id from sp_alert_record a where a.id=? and a.status<>'RESOLVED' and
            (exists(select 1 from sp_flow f where f.id=a.flow_id and coalesce(f.tenant_id,'default')=?)
            or (a.flow_id is null and coalesce(a.tenant_id,'default')=?)) for update
            """,String.class,id,tenant,tenant);
        if(current.isEmpty())throw new IllegalArgumentException("告警已恢复或不可用");
        var before=owners(tenant,List.of(id));
        db.update("""
            insert into sp_alert_owner(alert_id,tenant_id,assignee,assigned_at,assigned_by) values(?,?,?,now(),?)
            on duplicate key update assignee=?,assigned_at=now(),assigned_by=?
            """,id,tenant,assignee,actor,assignee,actor);
        policy.change(tenant,actor,"告警指派",id,Map.of("负责人",List.of(before.isEmpty()?"未分配":before.get(0).get("assignee"),assignee)));
    }

    // 仅处理显式设置宽限时间的流程。停用期间不累计缺口；跨重启追踪上一次已检查窗口。
    @Scheduled(initialDelay=45000,fixedDelay=60000)
    public void reconcile(){
        var routes=db.queryForList("""
            select f.id,f.name,f.enabled,f.cron,r.tenant_id,r.grace_minutes,r.last_checked,r.updated_at
            from sp_alert_routing r inner join sp_flow f on r.flow_id=f.id and r.tenant_id=coalesce(f.tenant_id,'default')
            where r.grace_minutes>0
            """);
        for(var row:routes){
            try { check(row,Instant.now()); }
            catch(RuntimeException ex){ LoggerFactory.getLogger(getClass()).warn("漏调度检查未完成 flow={}",row.get("id"),ex); }
        }
        // 人工转派优先。只给规则启用后创建且尚未分配的告警设置负责人。
        db.update("""
            insert ignore into sp_alert_owner(alert_id,tenant_id,assignee,assigned_at,assigned_by)
            select a.id,r.tenant_id,r.assignee,now(),'system'
            from sp_alert_record a join sp_alert_routing r on r.flow_id=a.flow_id and a.create_date>=r.updated_at
            join sp_user u on u.username=r.assignee and coalesce(u.tenant_id,'default')=r.tenant_id
            join sp_flow f on f.id=r.flow_id and coalesce(f.tenant_id,'default')=r.tenant_id
            left join sp_alert_owner o on o.alert_id=a.id
            where a.status='OPEN' and o.alert_id is null and u.enabled='1' and u.role in ('admin','editor','operator')
            """);
    }
    private void check(Map<String,Object> row,Instant now){
        int grace=((Number)row.get("grace_minutes")).intValue();
        String id=row.get("id").toString(), tenant=row.get("tenant_id").toString();
        String cron=Objects.toString(row.get("cron"),"");
        Instant end=now.minus(Duration.ofMinutes(grace));
        Timestamp previous=db.queryForObject("select last_checked from sp_alert_routing where tenant_id=? and flow_id=?",Timestamp.class,tenant,id);
        if(previous==null || !end.isAfter(previous.toInstant()))return;
        Date cursor=previous;
        Instant checked=end;
        boolean active=schedulerEnabled && "1".equals(row.get("enabled")) && !cron.isBlank();
        // 以真实检查过的时间作为水位。短周期计划或长时间离线时，下一轮继续扫描余下区间。
        for(int i=0;active && i<120;i++){
            Date expected=schedules.nextFire(id,cron,cursor);
            if(expected==null || expected.toInstant().isAfter(end))break;
            cursor=expected;
            if(i==119)checked=expected.toInstant();
            int runs=db.queryForObject("""
                select count(*) from sp_execution_record where flow_id=? and trigger_type='SCHEDULED'
                and start_time>=? and start_time<=?
                """,Integer.class,id,expected,Timestamp.from(expected.toInstant().plus(Duration.ofMinutes(grace))));
            if(runs==0){
                String key=UUID.nameUUIDFromBytes((id+"-miss-"+expected.getTime()).getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString().replace("-","");
                db.update("""
                    insert ignore into sp_alert_record(id,rule_id,rule_name,flow_id,flow_name,level,message,status,notified,create_date)
                    values(?,'missed-schedule','调度未按时执行',?,?,'WARN',?,'OPEN','0',now())
                    """,key,id,row.get("name"),"计划时间 "+new Timestamp(expected.getTime())+"，宽限 "+grace+" 分钟内未发现定时运行。");
            }
        }
        db.update("update sp_alert_routing set last_checked=? where tenant_id=? and flow_id=? and last_checked=?",
                Timestamp.from(checked),tenant,id,previous);
    }
}
