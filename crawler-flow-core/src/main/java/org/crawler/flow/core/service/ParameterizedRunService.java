package org.crawler.flow.core.service;
import java.util.*;
import org.crawler.flow.core.Crawler;
import org.crawler.flow.core.model.ExecutionRecord;
import org.crawler.flow.core.model.CrawlerFlow;
import org.crawler.flow.model.CrawlerOutput;
import org.springframework.stereotype.Service;
/**
 * 参数化运行 + 小样本试跑：params 覆盖/注入流程变量，limit 限量
 * （循环次数截断 + 输出条数截断，见 Crawler/CrawlerContext 的 __limit 处理）。
 * trial=true 时默认 limit=10 且 triggerType=TEST；async=true 后台运行立即返回。
 */
@Service
public class ParameterizedRunService {
    public static final int TRIAL_MAX = 10;

    /** 缺省值由运行模式决定。禁止把非法值或小数隐式变成不限量。 */
    public static int parseLimit(Object value) {
        String text=Objects.toString(value,"").trim();
        if (text.matches("[0-9]+")) {
            try { return Integer.parseInt(text); }
            catch (NumberFormatException tooLarge) { /* 统一返回参数错误 */ }
        }
        throw new IllegalArgumentException("限量必须为非负整数");
    }

    /** 已经排队或保存在历史中的旧试跑可能没有合法上限。 */
    public static int restoredTrialLimit(Object value) {
        try { return effectiveLimit(parseLimit(value),true); }
        catch (IllegalArgumentException invalid) { return TRIAL_MAX; }
    }

    static int effectiveLimit(Integer limit, boolean trial) {
        if (limit==null) return trial ? TRIAL_MAX : 0;
        if (trial && (limit<1 || limit>TRIAL_MAX))
            throw new IllegalArgumentException("试跑限量必须为 1 到 "+TRIAL_MAX+" 的整数");
        if (limit<0) throw new IllegalArgumentException("限量必须为非负整数");
        return limit;
    }

    private final Crawler crawler; private final CrawlerFlowService flowService;
    private final org.springframework.jdbc.core.JdbcTemplate jdbc;
    public ParameterizedRunService(Crawler crawler,CrawlerFlowService flowService,
            org.springframework.jdbc.core.JdbcTemplate jdbc){
        this.crawler=crawler; this.flowService=flowService; this.jdbc=jdbc;
    }
    @org.springframework.beans.factory.annotation.Autowired(required=false) private ExecutionQueueService queue;
    @org.springframework.beans.factory.annotation.Autowired private TrialResultService trialResults;

    public void assertTenant(String id,String tenant) {
        flowService.assertTenant(id,tenant);
    }

    /** 流程参数 schema（root param-schema） */
    public java.util.List<java.util.Map<String,Object>> paramSchema(String id){
        CrawlerFlow flow=flowService.get(id);
        return ParameterHistoryProtection.publicSchema(FlowTransferService.parseParamSchema(flow==null?null:flow.getXml()));
    }
    public Map<String,Object> run(String id,Map<String,Object> params,Integer limit,boolean trial,boolean async){
        CrawlerFlow flow=flowService.get(id);
        if(flow==null||flow.getXml()==null) throw new IllegalArgumentException("流程不存在: "+id);
        int effectiveLimit=effectiveLimit(limit,trial);
        // 参数 schema 校验/补默认/类型转换
        Map<String,Object> effectiveParams=FlowTransferService.applyParamSchema(
            FlowTransferService.parseParamSchema(flow.getXml()),params);
        Map<String,Object> variables=new HashMap<>();
        variables.putAll(effectiveParams);
        String historyId=saveHistory(flow,effectiveParams,effectiveLimit,trial);
        variables.remove("__limit");
        if(effectiveLimit>0) variables.put("__limit",effectiveLimit);
        variables.put("__trial",trial);
        String trigger=trial?ExecutionRecord.TRIGGER_TEST:ExecutionRecord.TRIGGER_MANUAL;
        Map<String,Object> out=new LinkedHashMap<>();
        out.put("flowId",id); out.put("flowName",flow.getName());
        out.put("limit",effectiveLimit); out.put("trial",trial);
        out.put("paramKeys",new ArrayList<>(effectiveParams.keySet())); out.put("historyId",historyId); out.put("params",ParameterHistoryProtection.redact(flow.getXml(),effectiveParams));
        if(async && queue!=null){
            out.putAll(queue.submit(flow,trigger,null,variables));out.put("async",true);
            if (trial) out.put("trialId",out.get("executionId"));
            return out;
        }
        if(async){
            new Thread(()->{
                try{ crawler.run(flow,variables,trigger); }catch(Exception ignore){/* 已落执行历史 */}
            },"gf-param-run-"+id).start();
            out.put("async",true); out.put("message","已在后台运行，可在运行记录查看结果");
            return out;
        }
        long start=System.currentTimeMillis();
        List<CrawlerOutput> outputs;
        if (trial && queue!=null) {
            var result=queue.runSyncResult(flow,variables,trigger);
            outputs=result.outputs();
            out.put("executionId",result.executionId());
            if (trialResults.isTemporary(result.executionId())) out.put("trialId",result.executionId());
        } else {
            outputs=crawler.run(flow,variables,trigger);
        }
        out.put("async",false);
        out.put("outputCount",outputs.size());
        out.put("durationMs",System.currentTimeMillis()-start);
        List<Map<String,Object>> preview=new ArrayList<>();
        for(CrawlerOutput o:outputs.subList(0,Math.min(outputs.size(),50))){
            Map<String,Object> m=new LinkedHashMap<>();
            m.put("nodeName",o.getNodeName());
            Map<String,Object> values=new LinkedHashMap<>();
            for(int i=0;i<o.getOutputNames().size();i++)
                values.put(o.getOutputNames().get(i),stringify(o.getValues().get(i)));
            m.put("values",values); preview.add(m);
        }
        out.put("outputs",preview);
        return out;
    }
    static Object stringify(Object v){
        if(v==null||v instanceof Number||v instanceof Boolean) return v;
        String s=String.valueOf(v);
        return s.length()>1000?s.substring(0,1000)+"…":s;
    }

    String saveHistory(CrawlerFlow flow,Map<String,Object> params,int limit,boolean trial){
        String id=UUID.randomUUID().toString().replace("-","");
        try{ jdbc.update("insert into sp_run_history (id,flow_id,flow_name,params_json,run_limit,trial,create_date) values (?,?,?,?,?,?,?)",
            id,flow.getId(),flow.getName(),com.alibaba.fastjson2.JSON.toJSONString(ParameterHistoryProtection.redact(flow.getXml(),params)),limit,trial?"1":"0",new Date());
        }catch(Exception ignore){ return null; }
        return id;
    }
    /** 历史原参数列表（最近 20 条） */
    public List<Map<String,Object>> history(String flowId){
        try{
            return protectedHistory(flowId,jdbc.queryForList(
              "select id,flow_id as flowId,flow_name as flowName,params_json as paramsJson,run_limit as runLimit,trial,create_date as createDate from sp_run_history where flow_id=? order by create_date desc limit 20",
              flowId));
        }catch(Exception e){ return List.of(); }
    }
    /** 按历史原参数重跑 */
    public Map<String,Object> rerun(String historyId,boolean async,String tenant){
        Map<String,Object> h;
        try{ h=jdbc.queryForMap("select flow_id,params_json,run_limit,trial from sp_run_history where id=?",historyId); }
        catch(Exception e){ throw new IllegalArgumentException("运行历史不存在: "+historyId); }
        assertTenant(String.valueOf(h.get("flow_id")),tenant);
        @SuppressWarnings("unchecked")
        Map<String,Object> params=com.alibaba.fastjson2.JSON.parseObject(String.valueOf(h.get("params_json")),Map.class);
        CrawlerFlow historyFlow=flowService.get(String.valueOf(h.get("flow_id")));
        if (historyFlow==null || ParameterHistoryProtection.requiresFreshValues(historyFlow.getXml(),params))
            throw new IllegalArgumentException("历史含敏感参数，请重新输入运行参数，不允许直接重跑");
        Integer limit=h.get("run_limit")==null?null:((Number)h.get("run_limit")).intValue();
        boolean trial="1".equals(String.valueOf(h.get("trial")));
        // 旧版本可能留下 0 或大于上限的试跑历史。重跑时恢复安全上限。
        if (trial) limit=restoredTrialLimit(limit);
        return run(String.valueOf(h.get("flow_id")),params,limit,trial,async);
    }
    public List<Map<String,Object>> trials(String flowId){
        try{
            return protectedHistory(flowId,jdbc.queryForList(
              "select id,flow_id as flowId,flow_name as flowName,params_json as paramsJson,output_count as outputCount,status,create_date as createDate,promote_date as promoteDate from sp_trial_result where flow_id=? order by create_date desc limit 20",
              flowId));
        }catch(Exception e){ return List.of(); }
    }
    private List<Map<String,Object>> protectedHistory(String flowId,List<Map<String,Object>> rows){
        CrawlerFlow flow=flowService.get(flowId);
        String xml=flow==null?null:flow.getXml();
        List<Map<String,Object>> result=new ArrayList<>();
        for(var row:rows){
            Map<String,Object> view=new LinkedHashMap<>(row);
            // Legacy JDBC result maps may return aliases in different case.
            Object raw=null;
            for(String key:new ArrayList<>(view.keySet())) if("paramsJson".equalsIgnoreCase(key)) raw=view.remove(key);
            try{
                @SuppressWarnings("unchecked")
                Map<String,Object> params=com.alibaba.fastjson2.JSON.parseObject(Objects.toString(raw,"{}"),Map.class);
                view.put("paramsJson",com.alibaba.fastjson2.JSON.toJSONString(ParameterHistoryProtection.redact(xml,params)));
                view.put("requiresParameters",ParameterHistoryProtection.requiresFreshValues(xml,params));
            }catch(Exception malformed){
                view.put("paramsJson","{}");
                view.put("requiresParameters",true);
            }
            result.add(view);
        }
        return result;
    }

    public Map<String,Object> promoteTrial(String trialId,String tenant){
        return trialResults.promote(trialId,tenant);
    }
    public List<Map<String,Object>> previewTrial(String trialId,String tenant){
        return trialResults.preview(trialId,tenant);
    }
}
