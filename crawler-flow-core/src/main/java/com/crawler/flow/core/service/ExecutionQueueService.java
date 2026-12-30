package com.crawler.flow.core.service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.LinkedBlockingDeque;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Semaphore;
import com.crawler.flow.model.CrawlerOutput;
import com.alibaba.fastjson2.JSON;
import java.util.function.Predicate;

import jakarta.annotation.PreDestroy;
import com.crawler.flow.core.Crawler;
import com.crawler.flow.core.model.ExecutionRecord;
import com.crawler.flow.core.model.CrawlerFlow;
import com.crawler.flow.core.repository.CrawlerFlowRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;

/** Bounded process-local admission queue. Duplicate active flows reuse the same execution. */
@Service
public class ExecutionQueueService {
    private final Crawler engine;
    private final ExecutionRecordService records;
    private final CrawlerFlowRepository flows;
    private final ThreadPoolExecutor pool;
    private final Map<String, Task> tasks = new ConcurrentHashMap<>();
    private final int capacity;
    private final boolean schedulerEnabled;
    private final String timezone;
    private final String misfirePolicy;
    @Value("${crawler.execution.task-timeout-ms:0}")
    private long taskTimeoutMillis;
    private final LinkedBlockingDeque<Runnable> waiting;
    private final Semaphore permits;
    private final java.util.concurrent.atomic.AtomicInteger pendingAdmissions=new java.util.concurrent.atomic.AtomicInteger();
    @org.springframework.beans.factory.annotation.Autowired(required=false) private ClusterAdmissionService cluster;
    private final ThreadLocal<ClusterAdmissionService.Lease> clusterLease=new ThreadLocal<>();
    public void attachExecution(String id){var lease=clusterLease.get();if(lease!=null)lease.attach(id);}
    private final ThreadLocal<Integer> depth=ThreadLocal.withInitial(()->0);
    @org.springframework.beans.factory.annotation.Autowired(required=false) private ExecutionQueueJournal journal;
    private volatile boolean closing;
    public boolean inside(){return depth.get()>0;}
    /** Only an encrypted journal can transfer a waiting task to another process after a restart. */
    public boolean durableWaiting(){return journal!=null&&journal.persistentPayloads();}
    public AutoCloseable enter() { return enter(()->closing); }
    public AutoCloseable enter(java.util.function.BooleanSupplier cancelled) {
        if(inside()){depth.set(depth.get()+1);return ()->depth.set(depth.get()-1);}
        if(pendingAdmissions.incrementAndGet()>capacity+pool.getMaximumPoolSize()){
            pendingAdmissions.decrementAndGet();throw new IllegalStateException("执行等待队列已满");
        }
        boolean local=false;
        try{
            while(!(local=permits.tryAcquire(150,TimeUnit.MILLISECONDS))){
                if(cancelled.getAsBoolean())throw new java.util.concurrent.CancellationException("执行等待已取消");
            }
            if(closing||cancelled.getAsBoolean())throw new java.util.concurrent.CancellationException("执行等待已取消");
            if(cluster!=null)clusterLease.set(cluster.acquire(cancelled));
        }catch(InterruptedException e){
            Thread.currentThread().interrupt();
            if(local)permits.release();
            throw new IllegalStateException("等待执行名额被中断");
        }catch(RuntimeException e){if(local)permits.release();throw e;}
        finally{pendingAdmissions.decrementAndGet();}
        depth.set(1);
        return ()->{
            depth.remove();var lease=clusterLease.get();clusterLease.remove();
            try{if(lease!=null)lease.close();}finally{permits.release();}
        };
    }
    @org.springframework.context.event.EventListener(org.springframework.boot.context.event.ApplicationReadyEvent.class)
    public void restoreWaiting(){
        if(journal==null)return;
        for(var row:journal.recover()){
            CrawlerFlow f=flows.findById(String.valueOf(row.get("flow_id"))).orElse(null);
            if(f==null)continue;
            f.setXml(String.valueOf(row.get("flow_xml")));f.setName(String.valueOf(row.get("flow_name")));
            Task task=new Task(String.valueOf(row.get("id")),f,String.valueOf(row.get("trigger_type")),
                row.get("next_fire") instanceof Date d?d:null,JSON.parseObject(String.valueOf(row.get("variables_json")),Map.class));
            task.queued=row.get("queued_at") instanceof Number n?n.longValue():System.currentTimeMillis();
            if("SCHEDULED".equals(task.trigger)&&!"1".equals(f.getEnabled())){
                if(journal.cancelQueued(task.id))records.transition(task.id,"CANCELLED","恢复时流程已停用，未执行旧计划");continue;
            }
            tasks.put(task.id,task);
            try{pool.execute(task);}catch(RejectedExecutionException full){tasks.remove(task.id);break;}
        }
    }

    public ExecutionQueueService(@Lazy Crawler engine, ExecutionRecordService records,
            CrawlerFlowRepository flows,
            @Value("${crawler.execution.max-concurrent:4}") int concurrent,
            @Value("${crawler.execution.task-queue-capacity:64}") int capacity,
            @Value("${crawler.job.enable:true}") boolean enabled,
            @Value("${crawler.job.timezone:}") String timezone,
            @Value("${crawler.job.misfire-policy:skip}") String misfirePolicy) {
        this.engine = engine;
        this.records = records;
        this.flows = flows;
        this.capacity = Math.max(1, capacity);
        this.schedulerEnabled = enabled;
        this.timezone = timezone.isBlank() ? java.time.ZoneId.systemDefault().getId()
                : java.time.ZoneId.of(timezone).getId();
        this.misfirePolicy = misfirePolicy;
        int maximum = Math.max(1, Math.min(32, concurrent));
        permits = new Semaphore(maximum,true);
        waiting = new LinkedBlockingDeque<>(this.capacity);
        pool = new ThreadPoolExecutor(maximum, maximum, 0L, TimeUnit.MILLISECONDS,
                waiting, runnable -> {
                    Thread thread = new Thread(runnable, "crawler-task");
                    thread.setDaemon(true);
                    return thread;
                }, new ThreadPoolExecutor.AbortPolicy());
    }

    @org.springframework.scheduling.annotation.Scheduled(initialDelay=30000,fixedDelay=30000)
    public void pumpWaiting(){
        if(journal==null||closing||waiting.remainingCapacity()==0)return;
        synchronized(this){
            for(var row:journal.recover()){
                String id=String.valueOf(row.get("id"));if(tasks.containsKey(id))continue;
                if(waiting.remainingCapacity()==0)break;
                CrawlerFlow f=flows.findById(String.valueOf(row.get("flow_id"))).orElse(null);if(f==null)continue;
                f.setXml(String.valueOf(row.get("flow_xml")));f.setName(String.valueOf(row.get("flow_name")));
                Task t=new Task(id,f,String.valueOf(row.get("trigger_type")),row.get("next_fire") instanceof Date date?date:null,JSON.parseObject(String.valueOf(row.get("variables_json")),Map.class));
                t.queued=row.get("queued_at") instanceof Number n?n.longValue():System.currentTimeMillis();
                if("SCHEDULED".equals(t.trigger)&&!"1".equals(f.getEnabled())){
                    if(journal.cancelQueued(id))records.transition(id,"CANCELLED","恢复时流程已停用，未执行旧计划");continue;
                }
                tasks.put(id,t);try{pool.execute(t);}catch(RejectedExecutionException e){tasks.remove(id);break;}
            }
        }
    }

    private class Task implements Runnable {
        final String id;
        final CrawlerFlow flow;
        final String trigger;
        final Date next;
        long queued = System.currentTimeMillis();
        volatile String state = "QUEUED";
        volatile long started;
        volatile boolean timedOut;
        volatile boolean claimed;
        boolean reused;
        boolean matches(CrawlerFlow candidate, String source, Map<String,Object> params) {
            return flow.getId().equals(candidate.getId())
                && ExecutionRecord.TRIGGER_TEST.equals(trigger)==ExecutionRecord.TRIGGER_TEST.equals(source)
                && variables.equals(params==null ? Map.of() : params);
        }
        final Map<String,Object> variables;
        final CompletableFuture<List<CrawlerOutput>> result=new CompletableFuture<>();

        Task(String id, CrawlerFlow flow, String trigger, Date next,Map<String,Object> variables) {
            this.variables=variables==null?new HashMap<>():new HashMap<>(variables);
            this.id = id;
            this.flow = flow;
            this.trigger = trigger;
            this.next = next;
        }

        public void run() {
            synchronized (ExecutionQueueService.this) {
                if (!"QUEUED".equals(state)||closing) return;
            }
            try (var permit=enter(()->closing||"CANCELLED".equals(state))) {
                synchronized(ExecutionQueueService.this){
                    if(!"QUEUED".equals(state)||closing)return;
                    state="RUNNING";started=System.currentTimeMillis();
                }
                if(journal!=null&&!journal.claim(id)){
                    result.completeExceptionally(new IllegalStateException("任务已由其他执行器领取"));tasks.remove(id);return;
                }
                claimed=true;
                records.transition(id, "RUNNING", null);
                result.complete(engine.runReserved(flow, variables, trigger, id));
            } catch (Exception exception) {
                records.failIfActive(id, "执行中断：" + exception.getMessage());
                result.completeExceptionally(exception);
            } finally {
                try {
                    synchronized (ExecutionQueueService.this) {
                        if (timedOut) records.transition(id, "FAILED", "执行超时（timeout，限制 "
                                + taskTimeoutMillis + " 毫秒），已请求引擎取消并结束本次执行。");
                    }
                    if (claimed && next == null) flows.executeCountIncrement(flow.getId(), new Date());
                    else if(claimed) flows.executeCountIncrementAndExecuteTime(flow.getId(), new Date(), next);
                } finally {
                    tasks.remove(id);
                    if(journal!=null&&claimed)journal.complete(id);
                }
            }
        }
    }

    public Map<String, Object> submit(CrawlerFlow flow, String trigger, Date next) {
        return submit(flow,trigger,next,new HashMap<>());
    }
    record SyncResult(String executionId,List<CrawlerOutput> outputs) {}

    public List<CrawlerOutput> runSync(CrawlerFlow flow,Map<String,Object> variables,String trigger){
        return runSyncResult(flow,variables,trigger).outputs();
    }
    SyncResult runSyncResult(CrawlerFlow flow,Map<String,Object> variables,String trigger){
        Task task;
        synchronized(this){
            task=tasks.values().stream().filter(t->t.matches(flow,trigger,variables)).findFirst().orElse(null);
            if(task==null)task=enqueue(flow,trigger,null,variables,false);
        }
        if(task.reused && journal!=null)return new SyncResult(task.id,journal.awaitResult(task.id,()->closing));
        try{return new SyncResult(task.id,task.result.get());}
        catch(InterruptedException e){Thread.currentThread().interrupt();cancel(task.id);throw new IllegalStateException("执行等待被中断");}
        catch(java.util.concurrent.ExecutionException e){if(e.getCause() instanceof RuntimeException x)throw x;throw new IllegalStateException("任务失败",e.getCause());}
    }
    public synchronized Map<String,Object> submit(CrawlerFlow flow,String trigger,Date next,Map<String,Object> variables){
        for(Task task:tasks.values())if(task.matches(flow,trigger,variables))
            return Map.of("executionId",task.id,"state",engine.executionProgress(task.id).getOrDefault("state",task.state),"reused",true);
        Task task=enqueue(flow,trigger,next,variables,false);
        return Map.of("executionId",task.id,"state",task.state,"reused",task.reused);
    }
    private synchronized Task enqueue(CrawlerFlow flow,String trigger,Date next,Map<String,Object> variables,boolean recover) {
        final ExecutionQueueJournal.Reservation reservation;
        java.util.function.Supplier<String> createRecord=()->{
            if(pool.getActiveCount()>=pool.getMaximumPoolSize()&&pool.getQueue().remainingCapacity()==0)
                throw new IllegalStateException("任务队列已满，请稍后再试");
            String id=records.start(flow.getId(),flow.getName(),trigger);
            if(id==null)throw new IllegalStateException("执行记录未创建，任务未提交");
            records.transition(id,"QUEUED",null);return id;
        };
        if(journal!=null)reservation=journal.reserve(flow,variables==null?Map.of():variables,trigger,next,createRecord);
        else reservation=new ExecutionQueueJournal.Reservation(createRecord.get(),"QUEUED",false);
        String id=reservation.executionId();
        Task task=new Task(id,flow,trigger,next,variables);
        task.reused=reservation.reused();task.state=reservation.state();
        if(task.reused)return task;
        tasks.put(id, task);
        try {
            pool.execute(task);
        } catch (RejectedExecutionException exception) {
            tasks.remove(id);
            if(journal!=null)journal.complete(id);
            records.failIfActive(id, "任务队列已满");
            throw new IllegalStateException("任务队列已满，请稍后再试");
        }
        return task;
    }

    public synchronized boolean cancel(String id) {
        Task task = tasks.get(id);
        if(task==null){
            if(journal!=null&&journal.cancelQueued(id)){records.transition(id,"CANCELLED","排队任务已取消");return true;}
            return engine.cancelExecution(id)||(cluster!=null&&cluster.command(id,"cancel"));
        }
        if ("QUEUED".equals(task.state)) {
            if(journal!=null&&!journal.cancelQueued(id))return engine.cancelExecution(id)||(cluster!=null&&cluster.command(id,"cancel"));
            task.state = "CANCELLED";
            pool.remove(task);
            tasks.remove(id);
            records.transition(id, "CANCELLED", "排队任务已取消");
            task.result.completeExceptionally(new java.util.concurrent.CancellationException("任务已取消"));
            if(journal!=null)journal.complete(id);
            return true;
        }
        return engine.cancelExecution(id)||(cluster!=null&&cluster.command(id,"cancel"));
    }

    public boolean pause(String id){return engine.pauseExecution(id)||(cluster!=null&&cluster.command(id,"pause"));}
    public boolean unpause(String id){return engine.unpauseExecution(id)||(cluster!=null&&cluster.command(id,"unpause"));}

    public Map<String, Object> snapshot(Predicate<String> allowed) {
        List<Map<String, Object>> items = new ArrayList<>();
        for (Task task : tasks.values()) {
            if (!allowed.test(task.flow.getId())) continue;
            Map<String, Object> row = row(task.id, task.flow.getId(), task.flow.getName(),
                    task.queued, task.started);
            row.put("state", task.state);
            row.put("admissionLimited", true);
            row.put("queuePosition", new ArrayList<>(waiting).indexOf(task) + 1);
            row.put("triggerType", task.trigger);
            row.put("timeoutRequested", task.timedOut);
            Map<String,Object> progress = engine.executionProgress(task.id);
            if (progress.isEmpty() && "RUNNING".equals(task.state)) {
                // The engine removes its context before durable finalization finishes.
                ExecutionRecord record = records.get(task.id);
                if (record != null && record.getStatus() != null) row.put("state", record.getStatus());
            }
            row.putAll(progress);
            items.add(row);
        }
        for (String id : engine.activeExecutionIds()) {
            if (tasks.containsKey(id)) continue;
            ExecutionRecord record = records.get(id);
            if (record == null || record.getFlowId() == null || !allowed.test(record.getFlowId())) continue;
            Map<String, Object> row = row(id, record.getFlowId(), record.getFlowName(),
                    record.getCreateDate() == null ? 0 : record.getCreateDate().getTime(),
                    record.getStartTime() == null ? 0 : record.getStartTime().getTime());
            row.put("admissionLimited", false);
            row.put("triggerType", record.getTriggerType());
            row.putAll(engine.executionProgress(id));
            items.add(row);
        }
        if(journal!=null){
            var listed=new java.util.HashSet<String>();for(var item:items)listed.add(String.valueOf(item.get("executionId")));
            for(var row:journal.metadata()){
                String id=String.valueOf(row.get("id")),flow=String.valueOf(row.get("flow_id"));
                if(listed.contains(id)||!allowed.test(flow))continue;
                var r=records.get(id);
                Map<String,Object> item=row(id,flow,String.valueOf(row.get("flow_name")),((Number)row.get("queued_at")).longValue(),r==null||r.getStartTime()==null?0:r.getStartTime().getTime());
                item.put("state",row.get("state"));item.put("admissionLimited",true);item.put("triggerType",row.get("trigger_type"));item.put("remote",true);
                if(r!=null){item.put("outputCount",r.getOutputCount()==null?0:r.getOutputCount());item.put("nodeTimings",r.getNodeTimingsJson()==null?List.of():JSON.parse(r.getNodeTimingsJson()));}
                items.add(item);listed.add(id);
            }
        }
        items.sort(Comparator.<Map<String,Object>,Boolean>comparing(item -> "QUEUED".equals(item.get("state")))
                .thenComparingLong(item -> "QUEUED".equals(item.get("state"))
                        ? ((Number)item.getOrDefault("queuePosition",0)).longValue()
                        : ((Number)item.get("queuedAt")).longValue()));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("items", items);
        result.put("active", items.stream().filter(item -> !"QUEUED".equals(item.get("state"))).count());
        result.put("otherActive", items.stream().filter(item -> !Boolean.TRUE.equals(item.get("admissionLimited"))).count());
        result.put("totalActive", items.stream().filter(item -> !"QUEUED".equals(item.get("state"))).count());
        result.put("taskTimeoutMs", Math.max(0, taskTimeoutMillis));
        result.put("admissionScope", "MANUAL,SCHEDULED,REST,PARAMETER,RESUME");
        result.put("durableWaiting", durableWaiting());
        result.put("queuePayloadProtection",journal==null?"UNAVAILABLE":journal.payloadProtection());
        result.put("queuePayloadErrors",journal==null?0:journal.payloadErrors());
        if(cluster!=null)result.put("cluster",cluster.snapshot());
        result.put("queued", items.stream().filter(item -> "QUEUED".equals(item.get("state"))).count());
        result.put("maxConcurrent", pool.getMaximumPoolSize());
        result.put("queueCapacity", capacity);
        result.put("schedulerEnabled", schedulerEnabled);
        result.put("timezone", timezone);
        result.put("misfirePolicy", misfirePolicy);
        return result;
    }

    /** Move one waiting task to the head without changing its execution record. */
    public synchronized boolean prioritize(String id, Predicate<String> allowed) {
        Task task = tasks.get(id);
        if(task==null&&journal!=null){
            for(var row:journal.metadata())if(id.equals(row.get("id"))&&allowed.test(String.valueOf(row.get("flow_id")))){
                if(!"QUEUED".equals(row.get("state")))return false;
                return journal.prioritize(id);
            }
        }
        if (task == null || !allowed.test(task.flow.getId())) {
            throw new IllegalArgumentException("找不到可操作的排队任务");
        }
        if (!"QUEUED".equals(task.state)||!waiting.contains(task))return false;
        if(journal!=null&&!journal.prioritize(id))return false;
        if(!waiting.remove(task))return false;
        waiting.addFirst(task);
        return true;
    }

    @org.springframework.scheduling.annotation.Scheduled(fixedDelayString="${crawler.execution.timeout-check-ms:1000}")
    public void checkTimeouts() {
        checkTimeouts(System.currentTimeMillis());
    }

    synchronized void checkTimeouts(long now) {
        if (taskTimeoutMillis <= 0) return;
        for (Task task : tasks.values()) {
            if (!"RUNNING".equals(task.state) || task.timedOut || task.started <= 0
                    || now - task.started < taskTimeoutMillis) continue;
            // The engine may still be finalizing outputs after removing its running context.
            // Do not call a completed execution a timeout solely because finalization is slow.
            if (engine.executionProgress(task.id).isEmpty()) continue;
            task.timedOut = true;
            if (!engine.cancelExecution(task.id)) task.timedOut = false;
        }
    }

    private Map<String, Object> row(String id, String flowId, String name, long queuedAt, long startedAt) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("executionId", id);
        row.put("flowId", flowId);
        row.put("flowName", name);
        row.put("queuedAt", queuedAt);
        row.put("startedAt", startedAt);
        return row;
    }

    @PreDestroy
    public synchronized void close() {
        closing=true;
        for (Task task : new ArrayList<>(tasks.values())) {
            if("QUEUED".equals(task.state)){
                pool.remove(task);tasks.remove(task.id);
                task.result.completeExceptionally(new IllegalStateException("服务关闭，等待任务将在重启后恢复"));
            }else cancel(task.id);
        }
        pool.shutdownNow();
        if(journal!=null)journal.releaseWaiting();
    }
}
