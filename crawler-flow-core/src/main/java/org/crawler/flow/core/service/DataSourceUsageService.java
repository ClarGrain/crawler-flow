package org.crawler.flow.core.service;

import java.io.StringReader;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import javax.xml.parsers.DocumentBuilderFactory;
import org.xml.sax.InputSource;
import com.alibaba.fastjson2.JSON;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class DataSourceUsageService {
    private final JdbcTemplate jdbc;
    private final Map<String,Map<String,Object>> health=new ConcurrentHashMap<>();
    public DataSourceUsageService(JdbcTemplate jdbc){this.jdbc=jdbc;}
    public Map<String,Object> describe(String id,String tenant){
        var refs=new ArrayList<Map<String,Object>>();int total=0;
        for(var row:jdbc.queryForList("""
                select id,name,xml,coalesce(tenant_id,'default') tenant,0 archived from sp_flow
                union all
                select id,name,xml,tenant_id tenant,1 archived from sp_flow_trash
                """)){
            if(uses(String.valueOf(row.get("xml")),id)){
                total++;
                if(tenant.equals(String.valueOf(row.get("tenant"))))refs.add(Map.of(
                        "id",row.get("id"),"name",Objects.toString(row.get("name"),"未命名流程"),
                        "archived",((Number)row.get("archived")).intValue()==1));
            }
        }
        var result=new LinkedHashMap<String,Object>();result.put("usageCount",total);result.put("flows",refs);result.put("otherTenantCount",total-refs.size());
        var saved=jdbc.queryForList("select status,duration_ms durationMs,checked_at checkedAt,automatic,check_minutes checkMinutes,failure_count failureCount,last_error lastError from sp_datasource_health where id=?",id);
        result.put("health",saved.isEmpty()?health.getOrDefault(id,Map.of("status","NOT_TESTED")):saved.get(0));return result;
    }
    public void assertUnused(String id){if(((Number)describe(id,"default").get("usageCount")).intValue()>0)throw new IllegalArgumentException("此数据源仍被流程引用，请先修改引用流程再删除");}
    public void record(String id,boolean success,long millis){
        if(id==null||id.isBlank())return;
        if(health.size()>1000)health.clear();
        health.put(id,Map.of("status",success?"OK":"FAILED","durationMs",millis,"checkedAt",System.currentTimeMillis()));
        jdbc.update("insert into sp_datasource_health(id,status,duration_ms,checked_at,failure_count) values(?,?,?,current_timestamp,?) on duplicate key update status=values(status),duration_ms=values(duration_ms),checked_at=values(checked_at),failure_count=if(values(status)='OK',0,failure_count+1)",id,success?"OK":"FAILED",millis,success?0:1);
        Integer failures=jdbc.queryForObject("select failure_count from sp_datasource_health where id=?",Integer.class,id);
        if(!success&&failures!=null&&failures==2){
            for(var flow:jdbc.queryForList("select f.id,f.name,f.xml from sp_flow f join sp_datasource_ownership own on own.datasource_id=? and own.tenant_id=coalesce(f.tenant_id,'default')",id))if(uses(String.valueOf(flow.get("xml")),id)){
                jdbc.update("insert into sp_alert_record(id,rule_id,rule_name,flow_id,flow_name,level,message,status,notified,create_date) values(?,?,?,?,?,'WARN',?,'OPEN','0',current_timestamp)",UUID.randomUUID().toString().replace("-",""),"datasource-"+id.substring(0,Math.min(20,id.length())),"数据源连接异常",flow.get("id"),flow.get("name"),"引用的数据源连续两次连接失败，请检查连接权限和数据库状态");
            }
        }
    }
    static boolean uses(String xml,String id){
        if(id==null||id.isBlank()||xml==null||xml.isBlank())return false;
        try{
            var factory=DocumentBuilderFactory.newInstance();factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl",true);factory.setFeature("http://xml.org/sax/features/external-general-entities",false);factory.setFeature("http://xml.org/sax/features/external-parameter-entities",false);factory.setXIncludeAware(false);factory.setExpandEntityReferences(false);
            var doc=factory.newDocumentBuilder().parse(new InputSource(new StringReader(xml)));
            var props=doc.getElementsByTagName("JsonProperty");
            for(int n=0;n<props.getLength();n++)if(id.equals(JSON.parseObject(props.item(n).getTextContent()).getString("datasourceId")))return true;
        }catch(Exception ignored){
            // Fail closed when a malformed flow mentions the datasource.
            return xml.contains(id);
        }
        return false;
    }
}
