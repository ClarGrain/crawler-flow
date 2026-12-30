package com.crawler.flow.core.service;

import com.alibaba.fastjson2.JSON;
import java.math.BigDecimal;
import java.util.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Opt-in, tenant-scoped quality checks. Never sends requests or changes crawler definitions. */
@Service
public class DataQualityAcceptanceService {
    private static final Logger log=LoggerFactory.getLogger(DataQualityAcceptanceService.class);
    private final JdbcTemplate jdbc;
    private final DataCenterService datasets;
    public DataQualityAcceptanceService(JdbcTemplate jdbc,DataCenterService datasets){this.jdbc=jdbc;this.datasets=datasets;}
    public Map<String,Object> rule(String tenant,String flow){
        datasets.guard(tenant,flow);
        var rows=jdbc.queryForList("select rules_json,version,enabled,updated_date from sp_data_quality_rule where flow_id=? and tenant_id=?",flow,tenant);
        if(rows.isEmpty())return Map.of("configured",false,"enabled",false);
        var row=rows.get(0);var result=new LinkedHashMap<String,Object>(JSON.parseObject(String.valueOf(row.get("rules_json"))));
        result.put("configured",true);result.put("enabled","1".equals(row.get("enabled")));result.put("version",row.get("version"));result.put("updatedDate",row.get("updated_date"));return result;
    }
    @Transactional
    public synchronized Map<String,Object> save(String tenant,String flow,Map<String,Object> input){
        datasets.guard(tenant,flow);
        var rules=normalize(input);
        String enabled=Boolean.TRUE.equals(input.get("enabled"))?"1":"0";
        Date now=new Date();String json=JSON.toJSONString(rules);
        int updated=jdbc.update("update sp_data_quality_rule set rules_json=?,enabled=?,version=version+1,updated_date=? where flow_id=? and tenant_id=?",json,enabled,now,flow,tenant);
        if(updated==0)jdbc.update("insert into sp_data_quality_rule (flow_id,tenant_id,rules_json,version,enabled,updated_date) values (?,?,?,1,?,?)",flow,tenant,json,enabled,now);
        return rule(tenant,flow);
    }
    public List<Map<String,Object>> checks(String tenant,String flow){
        datasets.guard(tenant,flow);
        return jdbc.queryForList("select c.execution_id executionId,c.rule_version ruleVersion,c.passed,c.report_json report,c.create_date createDate from sp_data_quality_check c where c.flow_id=? and c.tenant_id=? order by c.create_date desc limit 50",flow,tenant);
    }
    /** Rules only evaluate runs begun after their latest save, avoiding retroactive alerts. */
    @Scheduled(initialDelay=60000,fixedDelay=30000)
    @Transactional
    public synchronized void checkCompleted(){
        try {
            var pending=jdbc.queryForList("select r.id executionId,r.flow_id flowId,r.flow_name flowName,q.tenant_id tenant,q.rules_json rulesJson,q.version ruleVersion from sp_data_quality_rule q join sp_flow f on f.id=q.flow_id and coalesce(f.tenant_id,'default')=q.tenant_id join sp_execution_record r on r.flow_id=q.flow_id left join sp_data_quality_check c on c.execution_id=r.id and c.rule_version=q.version where q.enabled='1' and r.end_time is not null and r.start_time>=q.updated_date and r.end_time<? and c.id is null and (coalesce(r.trigger_type,'')<>'TEST' or exists(select 1 from sp_trial_result t where t.id=r.id and t.status='FORMAL')) order by r.start_time asc limit 40",new Date(System.currentTimeMillis()-2000));
            for(var row:pending)evaluate(row);
        } catch (org.springframework.jdbc.BadSqlGrammarException e){
            log.debug("质量检查表尚未初始化，等待下一轮",e);
        }
    }
    @SuppressWarnings("unchecked")
    private void evaluate(Map<String,Object> item){
        String tenant=String.valueOf(item.get("tenant")),flow=String.valueOf(item.get("flowId")),execution=String.valueOf(item.get("executionId"));
        var rows=datasets.completeRows(tenant,flow,execution,"");
        long total=jdbc.queryForObject("select count(*) from sp_execution_output where execution_id=? and flow_id=?",Long.class,execution,flow);
        var previous=jdbc.queryForList("select p.output_count n from sp_execution_record p where p.flow_id=? and p.id<>? and (coalesce(p.trigger_type,'')<>'TEST' or exists(select 1 from sp_trial_result t where t.id=p.id and t.status='FORMAL')) and p.status in ('SUCCESS','PARTIALLY_SUCCEEDED') and p.start_time<(select x.start_time from sp_execution_record x where x.id=?) order by p.start_time desc limit 1",flow,execution,execution);
        Long prev=previous.isEmpty()||previous.get(0).get("n")==null?null:((Number)previous.get(0).get("n")).longValue();
        var report=assess(rows,JSON.parseObject(String.valueOf(item.get("rulesJson"))),total,prev);
        boolean passed=Boolean.TRUE.equals(report.get("passed"));
        String id=UUID.randomUUID().toString().replace("-","");Date now=new Date();
        jdbc.update("insert into sp_data_quality_check (id,execution_id,flow_id,tenant_id,rule_version,passed,report_json,create_date) values (?,?,?,?,?,?,?,?)",id,execution,flow,tenant,item.get("ruleVersion"),passed?"1":"0",JSON.toJSONString(report),now);
        if(!passed){
            String message="数据质量未通过，执行 "+execution+"："+String.join("；",(List<String>)report.get("issues"));
            if(message.length()>1000)message=message.substring(0,1000);
            jdbc.update("insert into sp_alert_record (id,rule_id,rule_name,flow_id,flow_name,level,message,status,notified,create_date) values (?,?,?,?,?,? ,?,'OPEN','0',?)",UUID.randomUUID().toString().replace("-",""),"quality-"+flow.substring(0,Math.min(24,flow.length())),"数据质量验收",flow,item.get("flowName"),"WARN",message,now);
        }
    }
    public static Map<String,Object> normalize(Map<String,Object> source){
        var out=new LinkedHashMap<String,Object>();
        out.put("required",String.valueOf(source.getOrDefault("required","")));
        out.put("numeric",String.valueOf(source.getOrDefault("numeric","")));
        out.put("rangeField",String.valueOf(source.getOrDefault("rangeField","")));
        String action=Objects.toString(source.get("action"),"report");
        if(!Set.of("report","block").contains(action))throw new IllegalArgumentException("质量策略仅支持 report 或 block");
        out.put("action",action);
        for(String field:List.of("min","duplicate","empty","drop","minValue","maxValue")){
            Object value=source.get(field);
            if(value==null||String.valueOf(value).isBlank())continue;
            double n;
            try{n=Double.parseDouble(String.valueOf(value));}catch(Exception e){throw new IllegalArgumentException("规则必须为数值："+field);}
            if(!Double.isFinite(n)||(!field.endsWith("Value")&&n<0)|| (List.of("duplicate","empty","drop").contains(field)&&n>100))throw new IllegalArgumentException("规则超出范围："+field);
            out.put(field,n);
        }
        if(out.containsKey("minValue")&&out.containsKey("maxValue")&&(double)out.get("minValue")>(double)out.get("maxValue"))throw new IllegalArgumentException("最小值不可大于最大值");
        return out;
    }
    public static Map<String,Object> assess(List<Map<String,Object>> rows,Map<String,Object> rules,long total,Long previous){
        var issues=new ArrayList<String>();var fields=new TreeSet<String>();rows.forEach(r->fields.addAll(r.keySet()));
        double min=num(rules,"min",0),maxDup=num(rules,"duplicate",100),maxEmpty=num(rules,"empty",100),drop=num(rules,"drop",100);
        if(total<min)issues.add("保存行数 "+total+" 低于 "+min);
        var signatures=new HashSet<String>();
        for(var row:rows){var ordered=new TreeMap<String,Object>();ordered.putAll(row);signatures.add(JSON.toJSONString(ordered));}
        double duplicate=rows.isEmpty()?0:100.0*(rows.size()-signatures.size())/rows.size();
        if(duplicate>maxDup+1e-9)issues.add("重复率 "+String.format(Locale.ROOT,"%.1f",duplicate)+"% 超过阈值");
        for(String f:list(rules.get("required")))if(rows.stream().anyMatch(r->blank(r.get(f))))issues.add(f+" 含空值");
        for(String f:list(rules.get("numeric")))if(rows.stream().anyMatch(r->number(r.get(f))==null))issues.add(f+" 含非数值");
        for(String f:fields){long count=rows.stream().filter(r->blank(r.get(f))).count();if(!rows.isEmpty()&&count*100.0/rows.size()>maxEmpty+1e-9)issues.add(f+" 空值率超过阈值");}
        String range=String.valueOf(rules.getOrDefault("rangeField",""));
        if(!range.isBlank()&&rows.stream().anyMatch(r->{Double n=number(r.get(range));return n==null||n<num(rules,"minValue",-Double.MAX_VALUE)||n>num(rules,"maxValue",Double.MAX_VALUE);} ))issues.add(range+" 存在超出范围或非数值");
        if(previous!=null&&previous>0&&total<previous*(1-drop/100))issues.add("较上一成功批次行数下降超过 "+drop+"%");
        var result=new LinkedHashMap<String,Object>();result.put("passed",issues.isEmpty());result.put("issues",issues);result.put("savedRows",total);result.put("sampleRows",rows.size());result.put("limited",total>rows.size());result.put("previousOutputRows",previous);result.put("duplicatePercent",duplicate);result.put("scope",total>rows.size()?"数据不完整，不可作为全量验收":"完整已保存数据");return result;
    }
    public static final class QualityRejectedException extends IllegalArgumentException {
        public QualityRejectedException(String message){super(message);}
    }
    /** Called by the execution layer before outputs are persisted. Disabled by default. */
    public boolean blocking(String flowId){
        if (flowId==null) return false;
        var rows=jdbc.queryForList("select rules_json from sp_data_quality_rule where enabled='1' and flow_id=?",String.class,flowId);
        return !rows.isEmpty() && "block".equals(JSON.parseObject(rows.get(0)).getString("action"));
    }

    public void beforePersist(String flowId,List<com.crawler.flow.model.CrawlerOutput> outputs){
        var configured=jdbc.queryForList("select tenant_id,rules_json from sp_data_quality_rule where flow_id=? and enabled='1'",flowId);
        if(configured.isEmpty())return;
        Map<String,Object> rules=JSON.parseObject(String.valueOf(configured.get(0).get("rules_json")));
        if(!"block".equals(rules.get("action")))return;
        var rows=outputs.stream().map(ExecutionOutputService::rowData).toList();
        var previous=jdbc.queryForList("select output_count from sp_execution_record r where flow_id=? and status='SUCCESS' and (coalesce(r.trigger_type,'')<>'TEST' or exists(select 1 from sp_trial_result t where t.id=r.id and t.status='FORMAL')) and output_count is not null order by start_time desc,id desc limit 1",Long.class,flowId);
        var report=assess(rows,rules,rows.size(),previous.isEmpty()?null:previous.get(0));
        if(Boolean.TRUE.equals(report.get("passed")))return;
        String id=UUID.randomUUID().toString().replace("-","");
        String serialized=JSON.toJSONString(rows);
        if(serialized.length()>16000000)throw new QualityRejectedException("质量不合格且隔离批次超过 16MB，未写入正式结果。请限量运行后检查规则");
        jdbc.update("insert into sp_data_quality_quarantine(id,flow_id,tenant_id,report_json,rows_json,create_date) values(?,?,?,?,?,current_timestamp)",id,flowId,configured.get(0).get("tenant_id"),JSON.toJSONString(report),serialized);
        throw new QualityRejectedException("数据质量拦截，结果已隔离，批次 "+id+"："+String.join("；",(List<String>)report.get("issues")));
    }
    public List<Map<String,Object>> quarantines(String tenant,String flow){
        datasets.guard(tenant,flow);
        return jdbc.queryForList("select id,report_json,create_date from sp_data_quality_quarantine where tenant_id=? and flow_id=? order by create_date desc limit 100",tenant,flow);
    }
    public String quarantineRows(String tenant,String id){
        var rows=jdbc.queryForList("select rows_json from sp_data_quality_quarantine where tenant_id=? and id=?",tenant,id);
        if(rows.isEmpty())throw new IllegalArgumentException("隔离批次不存在或无权访问");
        return String.valueOf(rows.get(0).get("rows_json"));
    }
    private static double num(Map<String,Object> rules,String key,double fallback){Object v=rules.get(key);return v instanceof Number n?n.doubleValue():fallback;}
    private static boolean blank(Object value){return value==null||String.valueOf(value).isBlank();}
    private static Double number(Object value){try{if(blank(value))return null;double n=new BigDecimal(String.valueOf(value)).doubleValue();return Double.isFinite(n)?n:null;}catch(Exception e){return null;}}
    private static List<String> list(Object value){return Arrays.stream(String.valueOf(value==null?"":value).split("[,，]")).map(String::trim).filter(s->!s.isEmpty()).toList();}
}
