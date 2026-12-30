package com.crawler.flow.core.service;


import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 彻底移除可运行的定义与版本。保留历史执行和归属信息，禁止跨租户恢复。 */
@Service
public class FlowRetirementService {
    private final JdbcTemplate db;
    private final WorkspacePolicy audit;

    public FlowRetirementService(JdbcTemplate db,WorkspacePolicy audit){
        this.db=db;
        this.audit=audit;
    }
    private long count(String table,String id){
        return db.queryForObject("select count(*) from "+table+" where flow_id=?", Long.class,id);
    }

    public Map<String,Object> impact(String tenant,String id){
        var rows=db.queryForList("""
                select id,name,deleted_at from sp_flow_trash
                where tenant_id=? and id=? and xml is not null
                """,tenant,id);
        if(rows.size()!=1)throw new IllegalArgumentException("流程已恢复或已清除");
        var result=new LinkedHashMap<>(rows.get(0));
        result.put("deleted_at",db.queryForObject("select deleted_at from sp_flow_trash where id=? and tenant_id=?",java.sql.Timestamp.class,id,tenant).getTime());
        result.put("versions",count("sp_flow_version",id));
        result.put("checkpoints",count("sp_execution_checkpoint",id));
        result.put("runs",count("sp_execution_record",id));
        result.put("outputs",count("sp_execution_output",id));
        return result;
    }

    @Transactional
    public void purge(String tenant,String actor,String id,String name,long deletedAt){
        var rows=db.queryForList("""
                select id,name from sp_flow_trash
                where id=? and tenant_id=? and xml is not null and deleted_at=? for update
                """,id,tenant,new java.sql.Timestamp(deletedAt));
        if(rows.size()!=1 || !name.equals(rows.get(0).get("name")))
            throw new IllegalArgumentException("名称不匹配或归档状态已改变，请刷新");
        if(count("sp_execution_queue",id)!=0)
            throw new IllegalArgumentException("有未结束的任务，无法清除");
        db.update("delete from sp_editor_draft where tenant_id=? and draft_key=?",tenant,id);
        db.update("delete from sp_alert_routing where tenant_id=? and flow_id=?",tenant,id);
        db.update("delete from sp_alert_rule where tenant_id=? and flow_id=?",tenant,id);
        for(String table:List.of("sp_flow_version","sp_flow_label","sp_flow_schedule","sp_flow_favorite",
                "sp_execution_checkpoint","sp_data_quality_rule","sp_data_change_rule","sp_dataset_policy")){
            db.update("delete from "+table+" where flow_id=?",id);
        }
        int n=db.update("""
                update sp_flow_trash set xml=null,cron=null,name=null,deleted_by=null
                where id=? and tenant_id=? and xml is not null
                """,id,tenant);
        if(n!=1)throw new IllegalStateException("归档状态已改变");
        audit.change(tenant,actor,"永久清除定义",id,Map.of("状态",List.of("回收站","已清除，运行历史保留")));
    }
}
