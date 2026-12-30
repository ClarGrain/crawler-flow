package com.crawler.flow.controller;

import java.lang.management.ManagementFactory;
import java.time.*;
import java.util.*;
import javax.sql.DataSource;
import com.crawler.flow.core.service.ExecutionQueueService;
import com.crawler.flow.core.service.WorkspaceService;
import com.crawler.flow.model.JsonBean;
import com.crawler.flow.core.service.FlowScheduleService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import jakarta.servlet.http.HttpServletRequest;

/** 只展示当前租户的任务和采集统计。实例级资源指标仅限管理员。 */
@RestController
@RequestMapping("/crawler/workspace")
public class WorkspaceController {
    @org.springframework.beans.factory.annotation.Autowired private com.crawler.flow.core.service.FlowScheduleService policies;
    @org.springframework.beans.factory.annotation.Autowired private com.crawler.flow.core.service.CrawlerFlowService flows;
    private final WorkspaceService workspace;
    private final ExecutionQueueService queue;
    private final JdbcTemplate jdbc;
    @Value("${crawler.selector-health.enabled:true}") private boolean selectorEnabled;
    @Value("${crawler.output.persist-max-rows:10000}") private int maxRows;
    @Value("${crawler.auth.enabled:true}") private boolean authEnabled;
    private void editPermission(HttpServletRequest req,boolean operator){
        String role=req.getSession(false)==null?"":Objects.toString(req.getSession(false).getAttribute(com.crawler.flow.security.AuthInterceptor.SESSION_ROLE),"");
        if(authEnabled&&!(operator?Set.of("admin","editor","operator"):Set.of("admin","editor")).contains(role))
            throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.FORBIDDEN,"当前角色不能执行此操作");
    }

    public WorkspaceController(WorkspaceService workspace, ExecutionQueueService queue, JdbcTemplate jdbc) {
        this.workspace=workspace;
        this.queue=queue;
        this.jdbc=jdbc;
    }

    @GetMapping("/labels")
    public JsonBean<?> labels(HttpServletRequest req) {
        return new JsonBean<>(workspace.labels(CrawlerFlowController.tenant(req)));
    }

    @PostMapping("/organize")
    public JsonBean<?> organize(@RequestBody WorkspaceService.LabelUpdate update,HttpServletRequest req) {
        workspace.label(CrawlerFlowController.tenant(req),update);
        return new JsonBean<>(true);
    }

    @GetMapping("/trash")
    public JsonBean<?> trash(HttpServletRequest req) {
        return new JsonBean<>(workspace.trash(CrawlerFlowController.tenant(req)));
    }

    @PostMapping("/restore")
    public JsonBean<?> restore(@RequestParam String id,HttpServletRequest req) {
        workspace.restore(CrawlerFlowController.tenant(req),id);
        return new JsonBean<>(true);
    }

    private Map<String,Object> status(String tenant) {
        Map<String,Object> data=queue.snapshot(id->jdbc.queryForObject(
                "select count(*) from sp_flow where id=? and coalesce(tenant_id,'default')=?",Integer.class,id,tenant)>0);
        data.put("selectorEnabled",selectorEnabled);
        data.put("maxRows",maxRows);
        data.put("now",System.currentTimeMillis());
        return data;
    }

    @GetMapping("/overview")
    public JsonBean<?> overview(HttpServletRequest req) {
        String tenant=CrawlerFlowController.tenant(req);
        Map<String,Object> data=status(tenant);
        ZoneId zone=ZoneId.systemDefault();
        java.sql.Timestamp today=java.sql.Timestamp.from(LocalDate.now(zone).atStartOfDay(zone).toInstant());
        String join=" from sp_execution_output o join sp_flow f on f.id=o.flow_id where coalesce(f.tenant_id,'default')=? and o.create_date>=?";
        data.put("savedToday",jdbc.queryForObject("select count(*)"+join,Long.class,tenant,today));
        data.put("savedMinute",jdbc.queryForObject("select count(*)"+join,Long.class,tenant,java.sql.Timestamp.from(Instant.now().minusSeconds(60))));
        data.put("slow",jdbc.queryForList("""
            select f.name,round(avg(r.duration_ms)) as duration from sp_execution_record r
            join sp_flow f on r.flow_id=f.id where coalesce(f.tenant_id,'default')=? and r.start_time>=?
            and r.duration_ms is not null group by f.id,f.name order by duration desc limit 3
            """,tenant,java.sql.Timestamp.from(LocalDate.now(zone).minusDays(6).atStartOfDay(zone).toInstant())));
        return new JsonBean<>(data);
    }

    @GetMapping("/calendar")
    public JsonBean<?> calendar(@RequestParam(required=false) String date,HttpServletRequest req) {
        String tenant=CrawlerFlowController.tenant(req);
        Map<String,Object> data=status(tenant);
        ZoneId zone=ZoneId.of(data.get("timezone").toString());
        LocalDate first;
        try { first=date==null ? LocalDate.now(zone) : LocalDate.parse(date); }
        catch(DateTimeException e) { throw new IllegalArgumentException("日期格式不正确"); }
        if(first.getYear()<1970||first.getYear()>2198) throw new IllegalArgumentException("日期超出支持范围");
        List<Map<String,Object>> rows=jdbc.queryForList("""
            select id,name,cron,enabled from sp_flow where coalesce(tenant_id,'default')=?
            and cron is not null and cron<>'' order by name
            """,tenant);
        data.putAll(calendarPreview(rows,policies,first,zone,100_000,1000));
        data.put("date",first.toString());
        data.put("flows",rows);
        return new JsonBean<>(data);
    }

    private record Fire(Map<String,Object> row,FlowScheduleService.PreparedSchedule schedule,Date at) {}
    /** Find collisions in chronological order within the displayed week and a bounded event budget.
     * Completing a whole group before truncation gives an explicit shared coverage boundary for all flows. */
    static Map<String,Object> calendarPreview(List<Map<String,Object>> rows,FlowScheduleService policies,
            LocalDate first,ZoneId displayZone,int eventBudget,int resultBudget){
        Instant start=first.atStartOfDay(displayZone).toInstant();
        Instant end=first.plusDays(7).atStartOfDay(displayZone).toInstant();
        var pending=new PriorityQueue<Fire>(Comparator.comparing(Fire::at).thenComparing(f->f.row().get("id").toString()));
        var excluded=new ArrayList<Map<String,Object>>();
        for(Map<String,Object> row:rows){
            String id=row.get("id").toString();
            var config=policies.options(id);
            row.putAll(config);
            try{
                var schedule=FlowScheduleService.prepare(row.get("cron").toString(),config);
                ZoneId local=schedule.zone();
                List<List<String>> days=new ArrayList<>();
                for(int i=0;i<7;i++){
                    LocalDate day=first.plusDays(i);
                    Date cursor=Date.from(day.atStartOfDay(local).toInstant().minusMillis(1));
                    Instant dayEnd=day.plusDays(1).atStartOfDay(local).toInstant();
                    List<String> times=new ArrayList<>();
                    // The seventh item remains a truncation sentinel for the six-item summary.
                    while(times.size()<7&&(cursor=schedule.nextFire(cursor))!=null&&cursor.toInstant().isBefore(dayEnd))
                        times.add(cursor.toInstant().atZone(local).toLocalTime().format(java.time.format.DateTimeFormatter.ISO_LOCAL_TIME));
                    days.add(times);
                }
                row.put("days",days);
                if("1".equals(row.get("enabled"))){
                    Date next=schedule.nextFire(Date.from(start.minusMillis(1)));
                    if(next!=null&&next.toInstant().isBefore(end))pending.add(new Fire(row,schedule,next));
                }
            }catch(RuntimeException invalid){
                row.put("error",Objects.toString(invalid.getMessage(),"调度配置无效"));
                row.put("days",List.of());
                if("1".equals(row.get("enabled")))excluded.add(Map.of("id",id,"name",Objects.toString(row.get("name"),id)));
            }
        }
        List<Map<String,Object>> conflicts=new ArrayList<>();
        int checked=0,conflictCount=0;
        Instant coveredUntil=end;
        while(!pending.isEmpty()){
            Date instant=pending.peek().at();
            List<Fire> group=new ArrayList<>();
            while(!pending.isEmpty()&&pending.peek().at().equals(instant))group.add(pending.remove());
            if(group.size()>eventBudget-checked){
                // Exclusive coverage boundary: the current collision group was not checked.
                coveredUntil=instant.toInstant();
                break;
            }
            checked+=group.size();
            if(group.size()>1){
                conflictCount++;
                if(conflicts.size()<resultBudget){
                    List<Map<String,Object>> participants=group.stream().map(f->Map.<String,Object>of(
                        "id",f.row().get("id"),"name",Objects.toString(f.row().get("name"),f.row().get("id").toString()),
                        "timezone",f.schedule().zone().getId(),"localTime",instant.toInstant().atZone(f.schedule().zone()).toOffsetDateTime().toString())).toList();
                    conflicts.add(Map.of("instant",instant.toInstant().toString(),"flows",group.size(),"participants",participants));
                }
            }
            for(Fire fire:group){
                Date next=fire.schedule().nextFire(instant);
                if(next!=null&&next.toInstant().isBefore(end))pending.add(new Fire(fire.row(),fire.schedule(),next));
            }
        }
        return Map.of("conflicts",conflicts,"conflictCoverage",Map.of(
                "from",start.toString(),"until",coveredUntil.toString(),"requestedUntil",end.toString(),"timezone",displayZone.getId(),
                "complete",coveredUntil.equals(end)&&excluded.isEmpty(),"checkedEvents",checked,"eventBudget",eventBudget,
                "conflictCount",conflictCount,"resultsTruncated",conflictCount>conflicts.size(),"excludedFlows",excluded));
    }

    @GetMapping("/schedule-policy") public JsonBean<?> policy(@RequestParam String id,HttpServletRequest req){
        flows.assertTenant(id,CrawlerFlowController.tenant(req));
        var result=policies.options(id);List<Date> next=new ArrayList<>();Date cursor=new Date();String cron=flows.get(id).getCron();
        var schedule=FlowScheduleService.prepare(cron,result);
        for(int i=0;i<5&&(cursor=schedule.nextFire(cursor))!=null;i++)next.add(cursor);
        result.put("nextTimes",next);return new JsonBean<>(result);
    }
    @PostMapping("/schedule-policy") public JsonBean<?> policySave(@RequestParam String id,@RequestBody Map<String,Object> body,HttpServletRequest req){
        editPermission(req,false);
        flows.assertTenant(id,CrawlerFlowController.tenant(req));
        policies.save(id,body);
        var flow=flows.get(id);if("1".equals(flow.getEnabled())){flows.stop(id);flows.start(id);}
        return new JsonBean<>(policies.options(id));
    }
    @GetMapping("/favorites") public JsonBean<?> favorites(HttpServletRequest req){
        return new JsonBean<>(policies.favorites(CrawlerFlowController.tenant(req),CrawlerFlowController.currentUser(req)));
    }
    @PostMapping("/favorite") public JsonBean<?> favorite(@RequestParam String id,@RequestParam boolean selected,HttpServletRequest req){
        flows.assertTenant(id,CrawlerFlowController.tenant(req));
        policies.favorite(CrawlerFlowController.tenant(req),CrawlerFlowController.currentUser(req),id,selected);
        return new JsonBean<>(true);
    }
    @PostMapping("/batch-status") public JsonBean<?> batch(@RequestBody Map<String,Object> body,HttpServletRequest req){
        editPermission(req,true);
        if(!(body.get("ids") instanceof List<?> ids)||ids.isEmpty()||ids.size()>500)throw new IllegalArgumentException("请选择1–500个流程");
        boolean enabled=Boolean.TRUE.equals(body.get("enabled"));List<Map<String,Object>> result=new ArrayList<>();
        for(var value:new LinkedHashSet<>(ids)){
            String id=String.valueOf(value);
            try{flows.assertTenant(id,CrawlerFlowController.tenant(req));if(enabled)flows.start(id);else flows.stop(id);result.add(Map.of("id",id,"ok",true));}
            catch(RuntimeException e){result.add(Map.of("id",id,"ok",false,"message",Objects.toString(e.getMessage(),"操作失败")));}
        }
        return new JsonBean<>(result);
    }

    @GetMapping("/monitor")
    public JsonBean<?> monitor(HttpServletRequest req) {
        Map<String,Object> data=status(CrawlerFlowController.tenant(req));
        var heap=ManagementFactory.getMemoryMXBean().getHeapMemoryUsage();
        data.put("heapUsed",heap.getUsed());
        data.put("heapMax",heap.getMax());
        data.put("threads",ManagementFactory.getThreadMXBean().getThreadCount());
        data.put("uptime",ManagementFactory.getRuntimeMXBean().getUptime());
        data.put("version",Objects.toString(getClass().getPackage().getImplementationVersion(),"开发版"));
        if(ManagementFactory.getOperatingSystemMXBean() instanceof com.sun.management.OperatingSystemMXBean os)
            data.put("cpu",os.getProcessCpuLoad());
        DataSource source=jdbc.getDataSource();
        if(source instanceof com.alibaba.druid.pool.DruidDataSource ds) {
            data.put("connections",ds.getActiveCount());
            data.put("maxConnections",ds.getMaxActive());
        }
        try {
            data.put("storage",jdbc.queryForObject("select sum(data_length+index_length) from information_schema.tables where table_schema=database()",Long.class));
        } catch(org.springframework.dao.DataAccessException ignored) { /* H2 或无统计权限 */ }
        return new JsonBean<>(data);
    }
}
