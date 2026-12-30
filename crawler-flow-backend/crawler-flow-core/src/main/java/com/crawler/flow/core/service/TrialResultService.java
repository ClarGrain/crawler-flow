package com.crawler.flow.core.service;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;
import com.alibaba.fastjson2.JSONWriter;
import java.util.*;
import com.crawler.flow.core.model.CrawlerFlow;
import com.crawler.flow.model.CrawlerOutput;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 新试跑以执行编号作为临时集主键。正式表只在转正事务中写入一次。 */
@Service
public class TrialResultService {
    private final JdbcTemplate db;
    private final ExecutionOutputService outputs;
    private final DataQualityAcceptanceService quality;

    public TrialResultService(JdbcTemplate db, ExecutionOutputService outputs, DataQualityAcceptanceService quality) {
        this.db=db;
        this.outputs=outputs;
        this.quality=quality;
    }

    static String encode(List<CrawlerOutput> rows) {
        List<Map<String,Object>> data=new ArrayList<>();
        for (CrawlerOutput row:rows) {
            Map<String,Object> entry=new LinkedHashMap<>();
            entry.put("nodeId",row.getNodeId());
            entry.put("nodeName",row.getNodeName());
            entry.put("values",ExecutionOutputService.rowData(row));
            data.add(entry);
        }
        return JSON.toJSONString(data, JSONWriter.Feature.WriteMapNullValue);
    }

    static List<CrawlerOutput> decode(String json) {
        List<CrawlerOutput> rows=new ArrayList<>();
        for (JSONObject entry:JSON.parseArray(json,JSONObject.class)) {
            CrawlerOutput row=new CrawlerOutput();
            row.setNodeId(entry.getString("nodeId"));
            row.setNodeName(entry.getString("nodeName"));
            entry.getJSONObject("values").forEach(row::addOutput);
            rows.add(row);
        }
        return rows;
    }

    public void stage(String executionId, CrawlerFlow flow, Map<String,Object> params, List<CrawlerOutput> rows) {
        if (executionId==null || rows.size()>ParameterizedRunService.TRIAL_MAX)
            throw new IllegalStateException("试跑记录缺失或超过试跑上限，未保存任何正式数据");
        db.update("""
            insert into sp_trial_result(id,flow_id,flow_name,params_json,outputs_json,output_count,status,create_date)
            values(?,?,?,?,?,?,'TEMP',current_timestamp)
            """,executionId,flow.getId(),flow.getName(),JSON.toJSONString(ParameterHistoryProtection.redact(flow.getXml(),params)),encode(rows),rows.size());
    }

    public boolean isTemporary(String executionId) {
        return Boolean.TRUE.equals(db.queryForObject(
            "select exists(select 1 from sp_trial_result where id=? and status='TEMP')", Boolean.class, executionId));
    }

    public List<Map<String,Object>> preview(String id,String tenant) {
        return decode(temporary(id,tenant,false).get("outputs_json").toString()).stream()
                .map(ExecutionOutputService::rowData).toList();
    }

    private Map<String,Object> temporary(String id,String tenant,boolean lock) {
        // 旧版本临时集没有可靠的执行关联，且可能早已写入正式表。禁止猜测批次并重复导入。
        var data=db.queryForList("""
            select t.flow_id,t.outputs_json,t.output_count from sp_trial_result t
            join sp_execution_record r on r.id=t.id and r.flow_id=t.flow_id
            join sp_flow f on f.id=t.flow_id
            where t.id=? and t.status='TEMP' and r.trigger_type='TEST' and r.status='SUCCESS'
            and coalesce(f.tenant_id,'default')=?
            """+(lock?" for update":""),id,tenant);
        if (data.isEmpty()) throw new IllegalArgumentException("临时集不可用、已转正式或未关联执行记录");
        return data.get(0);
    }

    /** Upgrade review: old TEST output rows were written before temporary staging existed.
     * The original rows remain untouched; only an explicitly confirmed complete successful
     * record can be made visible again after current quality verification. */
    private Map<String,Object> legacyRecord(String id,String tenant,boolean lock) {
        var rows=db.queryForList("""
            select r.flow_id,r.flow_name,r.status,r.output_count from sp_execution_record r
              join sp_flow f on f.id=r.flow_id
             where r.id=? and r.trigger_type='TEST' and coalesce(f.tenant_id,'default')=?
             and not exists(select 1 from sp_trial_result t where t.id=r.id)
            """+(lock?" for update":""),id,tenant);
        if(rows.isEmpty()) throw new IllegalArgumentException("存量试跑不存在、已转正式或无权操作");
        return rows.get(0);
    }

    private long legacyCount(String id,String flow) {
        Long count=db.queryForObject("select count(*) from sp_execution_output where execution_id=? and flow_id=?",Long.class,id,flow);
        return count==null?0:count;
    }

    public Map<String,Object> legacyPreview(String id,String tenant,int page) {
        var record=legacyRecord(id,tenant,false);
        String flow=String.valueOf(record.get("flow_id"));
        long count=legacyCount(id,flow);
        if(count==0)throw new IllegalArgumentException("没有可核查的存量明细");
        int offset=Math.max(0,Math.min(page,10000)-1)*50;
        var rows=db.queryForList("select data_json from sp_execution_output where execution_id=? and flow_id=? order by row_index,id limit 50 offset ?",id,flow,offset);
        var preview=rows.stream().map(row->JSON.parseObject(String.valueOf(row.get("data_json")))).toList();
        boolean eligible="SUCCESS".equals(record.get("status")) && record.get("output_count") instanceof Number n
            && n.longValue()==count && count<=outputs.persistenceLimit(flow);
        return Map.of("executionId",id,"savedRows",count,"expectedRows",Objects.toString(record.get("output_count"),""),
            "eligible",eligible,"page",Math.max(1,page),"rows",preview);
    }

    @Transactional(noRollbackFor=DataQualityAcceptanceService.QualityRejectedException.class)
    public Map<String,Object> restoreLegacy(String id,String tenant,long confirmedCount) {
        var record=legacyRecord(id,tenant,true);
        String flow=String.valueOf(record.get("flow_id"));
        long count=legacyCount(id,flow);
        if(!"SUCCESS".equals(record.get("status")) || !(record.get("output_count") instanceof Number expected)
            || count<=0 || count!=expected.longValue() || count!=confirmedCount || count>outputs.persistenceLimit(flow)
            || !Long.valueOf(count).equals(db.queryForObject("select count(*) from sp_execution_output where execution_id=?",Long.class,id)))
            throw new IllegalArgumentException("历史批次不完整、状态已改变或超过保存上限，未恢复任何数据");
        List<CrawlerOutput> rows=new ArrayList<>();
        for(var row:db.queryForList("select node_id,node_name,data_json from sp_execution_output where execution_id=? and flow_id=? order by row_index,id",id,flow)){
            var output=new CrawlerOutput();
            output.setNodeId(Objects.toString(row.get("node_id"),null));
            output.setNodeName(Objects.toString(row.get("node_name"),null));
            JSON.parseObject(String.valueOf(row.get("data_json"))).forEach(output::addOutput);
            rows.add(output);
        }
        if(rows.size()!=count)throw new IllegalStateException("历史明细已改变，请重新核查");
        quality.beforePersist(flow,rows);
        // No rewrite or duplicate insertion into sp_execution_output.
        db.update("""
            insert into sp_trial_result(id,flow_id,flow_name,params_json,outputs_json,output_count,status,create_date,promote_date)
            values(?,?,?,'{}','[]',?,'FORMAL',current_timestamp,current_timestamp)
            """,id,flow,record.get("flow_name"),count);
        return Map.of("executionId",id,"status","FORMAL","restoredRows",count);
    }

    @Transactional(noRollbackFor=DataQualityAcceptanceService.QualityRejectedException.class)
    public Map<String,Object> promote(String id,String tenant) {
        Map<String,Object> trial=temporary(id,tenant,true);
        String flow=trial.get("flow_id").toString();
        var rows=decode(trial.get("outputs_json").toString());
        int max=outputs.persistenceLimit(flow);
        if (rows.size()!=((Number)trial.get("output_count")).intValue() || rows.size()>max)
            throw new IllegalArgumentException("临时集不完整或超过当前保存上限，未转正式");
        // 正式查询会过滤尚未转正的行。这里必须检查原始表，避免覆盖升级前的存量。
        if (!Long.valueOf(0).equals(db.queryForObject(
                "select count(*) from sp_execution_output where execution_id=?",Long.class,id)))
            throw new IllegalArgumentException("无法确认该执行尚未保存，已停止转正式");
        // 质量拦截时仅保留隔离报告，临时集和正式结果均不变。
        quality.beforePersist(flow,rows);
        outputs.persistRows(id,flow,rows,max);
        if (db.update("update sp_trial_result set status='FORMAL',promote_date=current_timestamp where id=? and status='TEMP'",id)!=1)
            throw new IllegalStateException("试跑集状态已改变，已取消转正式");
        return Map.of("trialId",id,"status","FORMAL","message","试跑临时集已转正式数据集");
    }
}
