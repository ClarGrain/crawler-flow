package com.crawler.flow.core.service;

import java.time.*;
import java.util.*;
import org.quartz.CronExpression;
import org.springframework.boot.*;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/** Per-flow clock and explicit holiday calendar. No implicit national holiday data. */
@Service @Order(2)
public class FlowScheduleService implements ApplicationRunner {
    private final JdbcTemplate jdbc;
    @org.springframework.beans.factory.annotation.Value("${crawler.job.timezone:}") private String defaultZone="";
    @org.springframework.beans.factory.annotation.Value("${crawler.job.misfire-policy:skip}") private String defaultMisfire="skip";
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    private org.springframework.beans.factory.ObjectProvider<com.crawler.flow.core.job.CrawlerJobManager> jobs;
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    private com.crawler.flow.core.repository.CrawlerFlowRepository flows;
    @org.springframework.context.event.EventListener(org.springframework.boot.context.event.ApplicationReadyEvent.class)
    public void refreshSchedulesAfterInitialization(){
        if(jobs==null||flows==null)return;
        for(var flow:flows.findAll()){
            if("1".equals(flow.getEnabled())&&flow.getCron()!=null&&!flow.getCron().isBlank())
                jobs.getObject().updateJob(flow);
        }
    }
    public FlowScheduleService(JdbcTemplate jdbc){this.jdbc=jdbc;}
    public void run(ApplicationArguments args){
        jdbc.execute("create table if not exists sp_flow_schedule(flow_id varchar(64) primary key, timezone varchar(64), weekdays varchar(32), excluded_dates text, included_dates text, misfire_policy varchar(20))");
        jdbc.execute("create table if not exists sp_flow_favorite(flow_id varchar(64), username varchar(128), tenant_id varchar(64), primary key(flow_id,username,tenant_id))");
    }
    public Map<String,Object> options(String id){
        var out=new LinkedHashMap<String,Object>();
        out.put("timezone",defaultZone==null||defaultZone.isBlank()?ZoneId.systemDefault().getId():defaultZone);
        out.put("weekdays","1,2,3,4,5,6,7");out.put("excludedDates","");out.put("includedDates","");out.put("misfirePolicy",defaultMisfire);
        try{
            var rows=jdbc.queryForList("select timezone,weekdays,excluded_dates,included_dates,misfire_policy from sp_flow_schedule where flow_id=?",id);
            if(!rows.isEmpty()){
                var r=rows.get(0);
                for(var pair:List.of(new String[]{"timezone","timezone"},new String[]{"weekdays","weekdays"},new String[]{"excludedDates","excluded_dates"},new String[]{"includedDates","included_dates"},new String[]{"misfirePolicy","misfire_policy"}))
                    if(r.get(pair[1])!=null)out.put(pair[0],r.get(pair[1]));
            }
        }catch(org.springframework.jdbc.BadSqlGrammarException notInitialized){ /* first initialization precedes new table */ }
        return out;
    }
    public static Map<String,String> normalize(Map<String,Object> input){
        var out=new LinkedHashMap<String,String>();
        out.put("timezone",ZoneId.of(Objects.toString(input.get("timezone"),ZoneId.systemDefault().getId())).getId());
        Set<String> days=new TreeSet<>();
        for(String d:Objects.toString(input.get("weekdays"),"1,2,3,4,5,6,7").split(",")){
            if(!d.trim().matches("[1-7]"))throw new IllegalArgumentException("工作日必须为 1–7");
            days.add(d.trim());
        }
        out.put("weekdays",String.join(",",days));
        for(String key:List.of("excludedDates","includedDates")){
            Set<String> dates=new TreeSet<>();
            for(String d:Objects.toString(input.get(key),"").split("[,，\\s]+")){
                if(d.isBlank())continue;
                dates.add(LocalDate.parse(d).toString());
            }
            if(dates.size()>366)throw new IllegalArgumentException("最多配置366个例外日期");
            out.put(key,String.join(",",dates));
        }
        String misfire=Objects.toString(input.get("misfirePolicy"),"skip");
        if(!List.of("skip","fire-once").contains(misfire))throw new IllegalArgumentException("错过策略不正确");
        out.put("misfirePolicy",misfire);
        return out;
    }
    @org.springframework.transaction.annotation.Transactional
    public void save(String id,Map<String,Object> input){
        var p=normalize(input);
        if(jdbc.update("update sp_flow_schedule set timezone=?,weekdays=?,excluded_dates=?,included_dates=?,misfire_policy=? where flow_id=?",p.get("timezone"),p.get("weekdays"),p.get("excludedDates"),p.get("includedDates"),p.get("misfirePolicy"),id)==0)
            jdbc.update("insert into sp_flow_schedule(flow_id,timezone,weekdays,excluded_dates,included_dates,misfire_policy) values(?,?,?,?,?,?)",id,p.get("timezone"),p.get("weekdays"),p.get("excludedDates"),p.get("includedDates"),p.get("misfirePolicy"));
    }
    public static boolean allowed(Map<String,Object> options,Date at){
        LocalDate day=at.toInstant().atZone(ZoneId.of(options.get("timezone").toString())).toLocalDate();
        String date=day.toString();
        if(Arrays.asList(options.get("includedDates").toString().split(",")).contains(date))return true;
        if(Arrays.asList(options.get("excludedDates").toString().split(",")).contains(date))return false;
        return Arrays.asList(options.get("weekdays").toString().split(",")).contains(String.valueOf(day.getDayOfWeek().getValue()));
    }
    public boolean allowed(String id,Date at){return allowed(options(id),at);}
    public Date nextFire(String id,String cron,Date after){
        if(cron==null||cron.isBlank())return null;
        return prepare(cron,options(id)).nextFire(after);
    }

    /** A request-scoped schedule: load policy and parse Cron once, then iterate candidates. */
    public static PreparedSchedule prepare(String cron,Map<String,Object> config){
        ZoneId zone=ZoneId.of(config.get("timezone").toString());
        try{
            CronExpression expression=cron==null||cron.isBlank()?null:new CronExpression(cron);
            if(expression!=null)expression.setTimeZone(TimeZone.getTimeZone(zone));
            return new PreparedSchedule(zone,expression,
                    new HashSet<>(Arrays.asList(config.get("weekdays").toString().split(","))),
                    new HashSet<>(Arrays.asList(config.get("includedDates").toString().split(","))),
                    new HashSet<>(Arrays.asList(config.get("excludedDates").toString().split(","))));
        }catch(java.text.ParseException e){throw new IllegalArgumentException("无效调度表达式");}
    }

    public static final class PreparedSchedule {
        private final ZoneId zone;
        private final CronExpression expression;
        private final Set<String> weekdays,included,excluded;
        private PreparedSchedule(ZoneId zone,CronExpression expression,Set<String> weekdays,Set<String> included,Set<String> excluded){
            this.zone=zone;this.expression=expression;this.weekdays=weekdays;this.included=included;this.excluded=excluded;
        }
        public ZoneId zone(){return zone;}
        private boolean allowed(LocalDate day){
            String date=day.toString();
            return included.contains(date)||!excluded.contains(date)&&weekdays.contains(String.valueOf(day.getDayOfWeek().getValue()));
        }
        public Date nextFire(Date after){
            if(expression==null)return null;
            Date next=expression.getNextValidTimeAfter(after);
            for(int days=0;next!=null&&days<=370;days++){
                LocalDate day=next.toInstant().atZone(zone).toLocalDate();
                if(allowed(day))return next;
                next=expression.getNextValidTimeAfter(Date.from(day.plusDays(1).atStartOfDay(zone).toInstant().minusMillis(1)));
            }
            return null;
        }
    }
    public List<String> favorites(String tenant,String user){
        return jdbc.queryForList("select flow_id from sp_flow_favorite where tenant_id=? and username=?",String.class,tenant,user);
    }
    public void favorite(String tenant,String user,String flow,boolean selected){
        jdbc.update("delete from sp_flow_favorite where tenant_id=? and username=? and flow_id=?",tenant,user,flow);
        if(selected)jdbc.update("insert into sp_flow_favorite(tenant_id,username,flow_id) values(?,?,?)",tenant,user,flow);
    }
}
