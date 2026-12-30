package com.crawler.flow.core.service;

import java.math.BigDecimal;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/** Explicit price/value monitoring. Alerts use the originating flow for tenant-scoped visibility. */
@Service
public class DataChangeService {
    private final JdbcTemplate jdbc;
    private final DataCenterService data;
    private final DataComparisonService comparisons;
    @org.springframework.beans.factory.annotation.Autowired
    private org.springframework.transaction.PlatformTransactionManager transactions;
    public DataChangeService(JdbcTemplate jdbc,DataCenterService data,DataComparisonService comparisons){this.jdbc=jdbc;this.data=data;this.comparisons=comparisons;}
    public Map<String,Object> rule(String tenant,String flow){
        data.guard(tenant,flow);
        var rows=jdbc.queryForList("select key_field,value_field,threshold_percent,enabled,updated_date from sp_data_change_rule where flow_id=? and tenant_id=?",flow,tenant);
        return rows.isEmpty()?Map.of("enabled","0","threshold_percent",10):rows.get(0);
    }
    public Map<String,Object> save(String tenant,String flow,Map<String,Object> body){
        data.guard(tenant,flow);
        String key=Objects.toString(body.get("key"),"").trim(),value=Objects.toString(body.get("value"),"").trim();
        double threshold;try{threshold=Double.parseDouble(Objects.toString(body.get("threshold"),"10"));}catch(Exception e){throw new IllegalArgumentException("波动比例必须是数字");}
        if(key.isBlank()||value.isBlank()||key.length()>500||value.length()>500||!Double.isFinite(threshold)||threshold<0||threshold>100000)
            throw new IllegalArgumentException("请设置唯一键、数值字段和有效波动百分比");
        jdbc.update("insert into sp_data_change_rule(flow_id,tenant_id,key_field,value_field,threshold_percent,enabled,updated_date) values(?,?,?,?,?,?,current_timestamp) on duplicate key update key_field=values(key_field),value_field=values(value_field),threshold_percent=values(threshold_percent),enabled=values(enabled),updated_date=values(updated_date)",flow,tenant,key,value,threshold,Boolean.TRUE.equals(body.get("enabled"))?"1":"0");
        return rule(tenant,flow);
    }
    public List<Map<String,Object>> events(String tenant,String flow){data.guard(tenant,flow);return jdbc.queryForList("select * from sp_data_change_event where flow_id=? and tenant_id=? order by create_date desc limit 100",flow,tenant);}
    @Scheduled(initialDelay=90000,fixedDelay=30000)
    public synchronized void check(){
        for(var rule:jdbc.queryForList("""
                select q.*,f.name from sp_data_change_rule q join sp_flow f
                  on f.id=q.flow_id and coalesce(f.tenant_id,'default')=q.tenant_id
                where q.enabled='1' order by q.flow_id
                """)){
            String flow=String.valueOf(rule.get("flow_id")),tenant=String.valueOf(rule.get("tenant_id"));
            // 先确定相邻批次，再排除已记录的变化。不能只取最新两个批次。
            var pairs=jdbc.queryForList("""
                    select s.id,s.previous_id from (
                      select r.id,r.start_time,lag(r.id) over(order by r.start_time,r.id) as previous_id
                      from sp_execution_record r where r.flow_id=? and r.status in ('SUCCESS','PARTIALLY_SUCCEEDED')
                      and (coalesce(r.trigger_type,'')<>'TEST' or exists(select 1 from sp_trial_result t where t.id=r.id and t.status='FORMAL'))
                      and r.end_time<?
                    ) s left join sp_data_change_event e on e.flow_id=? and e.after_execution=s.id
                    where s.previous_id is not null and s.start_time>=? and e.id is null
                    order by s.start_time,s.id limit 25
                    """,flow,new Date(System.currentTimeMillis()-2000),flow,rule.get("updated_date"));
            for(var pair:pairs){
                try{
                    compare(rule,flow,tenant,String.valueOf(pair.get("previous_id")),String.valueOf(pair.get("id")));
                }catch(org.springframework.dao.DuplicateKeyException duplicate){
                    // 另一实例已经写入同一批次，不重复通知。
                }catch(RuntimeException error){
                    org.slf4j.LoggerFactory.getLogger(getClass()).warn("变化规则检查失败 flow={} 批次={} 原因={}",
                            flow,pair.get("id"),error.getMessage());
                }
            }
        }
    }

    private void compare(Map<String,Object> rule,String flow,String tenant,String previous,String current){
        var diff=comparisons.create(tenant,flow,previous,current,String.valueOf(rule.get("key_field")));
        String id=String.valueOf(diff.get("comparisonId")),field=String.valueOf(rule.get("value_field"));
        long changed=0;int page=1;Map<String,Object> result=diff;
        do{
            for(Object entry:(List<?>)result.get("changed")){
                var pair=(Map<?,?>)entry;
                if(exceeds(((Map<?,?>)pair.get("before")).get(field),((Map<?,?>)pair.get("after")).get(field),((Number)rule.get("threshold_percent")).doubleValue()))changed++;
            }
            if(page>=((Number)result.get("pages")).intValue())break;
            result=comparisons.page(tenant,id,++page,200);
        }while(true);
        final long count=changed;
        Runnable save=()->{
            jdbc.update("""
                insert into sp_data_change_event(id,flow_id,tenant_id,before_execution,after_execution,comparison_id,change_count,create_date)
                values(?,?,?,?,?,?,?,current_timestamp)
                """,UUID.randomUUID().toString().replace("-",""),flow,tenant,previous,current,id,count);
            if(count>0)jdbc.update("""
                insert into sp_alert_record(id,rule_id,rule_name,flow_id,flow_name,level,message,status,notified,create_date)
                values(?,?,?,?,?,'WARN',?,'OPEN','0',current_timestamp)
                """,UUID.randomUUID().toString().replace("-",""),"change-"+flow.substring(0,Math.min(25,flow.length())),
                "字段变化监控",flow,rule.get("name"),field+" 有 "+count+" 项变动超过 "+rule.get("threshold_percent")+"%，执行 "+current);
        };
        // 事件同时是去重依据，写告警失败时必须允许下一次检查重试。
        if(transactions!=null)new org.springframework.transaction.support.TransactionTemplate(transactions)
                .executeWithoutResult(status->save.run());
        else if(jdbc.getDataSource()==null)save.run();
        else throw new IllegalStateException("缺少变化告警事务管理器");
    }
    static boolean exceeds(Object before,Object after,double threshold){
        try{
            BigDecimal a=new BigDecimal(String.valueOf(before).replaceAll("^[£¥￥$€]\\s*","").replace(",",""));
            BigDecimal b=new BigDecimal(String.valueOf(after).replaceAll("^[£¥￥$€]\\s*","").replace(",",""));
            if(a.signum()==0)return b.signum()!=0;
            return b.subtract(a).abs().multiply(BigDecimal.valueOf(100)).compareTo(a.abs().multiply(BigDecimal.valueOf(threshold)))>0;
        }catch(Exception e){return false;}
    }
}
