package org.crawler.flow.security;

import jakarta.servlet.http.HttpServletRequest;
import java.util.*;
import org.crawler.flow.core.service.WorkspacePolicy;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** 留下可比对的配置元数据。原始 XML、凭据、URL、请求正文均不进入审计差异。 */
@Component
public class ChangeRecorder {
    private static final String KEY=ChangeRecorder.class.getName();
    private static final Set<String> FLOW_PATHS=Set.of("/crawler/save","/crawler/version/rollback","/crawler/remove",
            "/crawler/workspace/restore","/crawler/start","/crawler/stop","/crawler/cron");
    private record Snapshot(String tenant,String actor,String path,String id,Map<String,Object> state){}
    private final WorkspacePolicy policy;
    private final JdbcTemplate db;
    public ChangeRecorder(WorkspacePolicy policy,JdbcTemplate db){this.policy=policy;this.db=db;}

    private Map<String,Object> read(String tenant,String path,String id){
        if(FLOW_PATHS.contains(path)){
            var found=db.queryForList("""
                select name,enabled,cron from sp_flow where id=? and coalesce(tenant_id,'default')=?
                """,id,tenant);
            if(found.isEmpty())return Map.of("状态","已归档或不存在");
            var row=found.get(0);
            int version=db.queryForObject("select coalesce(max(version_no),0) from sp_flow_version where flow_id=?",Integer.class,id);
            return Map.of("名称",Objects.toString(row.get("name"),""),"启用","1".equals(row.get("enabled")),
                    "调度",Objects.toString(row.get("cron"),"未设置"),"版本",version);
        }
        if(path.startsWith("/alerts/records/")){
            var result=db.queryForList("select status from sp_alert_record where id=?",String.class,id);
            if(!result.isEmpty())return Map.of("处理状态",result.get(0));
        }
        if(path.startsWith("/alerts/rules/")){
            var rows=db.queryForList("select name,type,threshold,enabled,cooldown_minutes from sp_alert_rule where id=? and tenant_id=?",id,tenant);
            if(!rows.isEmpty())return rows.get(0);
        }
        return Map.of();
    }
    public void before(HttpServletRequest req,String tenant,String actor,String path){
        if(!FLOW_PATHS.contains(path) && !(path.startsWith("/alerts/") && "POST".equals(req.getMethod())))return;
        String id=req.getParameter("id");
        if(id==null||id.isBlank()||id.length()>128)return;
        try {
            req.setAttribute(KEY,new Snapshot(tenant,actor,path,id,read(tenant,path,id)));
        } catch(RuntimeException e){warn(e);}
    }
    public void after(HttpServletRequest req){
        if(!(req.getAttribute(KEY) instanceof Snapshot s))return;
        try {
            var after=read(s.tenant,s.path,s.id);
            var fields=new LinkedHashSet<>(s.state.keySet());
            fields.addAll(after.keySet());
            var changes=new LinkedHashMap<String,Object>();
            for(String field:fields){
                Object a=s.state.get(field),b=after.get(field);
                if(!Objects.equals(a,b))changes.put(field,Arrays.asList(a,b));
            }
            policy.change(s.tenant,s.actor,AuthInterceptor.actionName(s.path),s.id,changes);
        }catch(RuntimeException e){warn(e);}
    }
    private static void warn(RuntimeException e){
        LoggerFactory.getLogger(ChangeRecorder.class).warn("配置变更摘要未记录 {}",e.getClass().getSimpleName());
    }
}
