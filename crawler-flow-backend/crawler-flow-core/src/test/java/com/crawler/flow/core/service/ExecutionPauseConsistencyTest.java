package com.crawler.flow.core.service;

import static org.junit.jupiter.api.Assertions.*;
import java.lang.reflect.*;
import java.util.*;
import com.crawler.flow.context.CrawlerContext;
import com.crawler.flow.core.Crawler;
import com.crawler.flow.core.model.ExecutionRecord;
import com.crawler.flow.core.repository.ExecutionRecordRepository;
import org.junit.jupiter.api.Test;

class ExecutionPauseConsistencyTest {
    static void set(Object target,String name,Object value)throws Exception {
        Field field=target.getClass().getDeclaredField(name);field.setAccessible(true);field.set(target,value);
    }
    @SuppressWarnings("unchecked")
    static void register(Crawler engine,String id,CrawlerContext context)throws Exception {
        Field field=Crawler.class.getDeclaredField("runningContexts");field.setAccessible(true);
        ((Map<String,CrawlerContext>)field.get(engine)).put(id,context);
    }
    static ExecutionRecordService records(ExecutionRecord record) {
        ExecutionRecordRepository repository=(ExecutionRecordRepository)Proxy.newProxyInstance(
            ExecutionRecordRepository.class.getClassLoader(),new Class<?>[]{ExecutionRecordRepository.class},(p,m,a)->{
                return switch(m.getName()) {
                    case "findById" -> Optional.of(record);
                    case "save" -> a[0];
                    case "updateActiveStatus" -> {
                        if(Set.of("RUNNING","PAUSED").contains(record.getStatus())) {record.setStatus((String)a[1]);yield 1;}
                        yield 0;
                    }
                    case "updateProgress" -> {
                        if(Set.of("RUNNING","PAUSED").contains(record.getStatus())) {record.setOutputCount((Integer)a[1]);record.setNodeTimingsJson((String)a[2]);yield 1;}
                        yield 0;
                    }
                    default -> throw new UnsupportedOperationException(m.getName());
                };
            });
        return new ExecutionRecordService(repository);
    }
    @Test void pauseAndResumePersistWithoutResettingStartTime()throws Exception {
        ExecutionRecord record=new ExecutionRecord();record.setId("run");record.setStatus("RUNNING");record.setStartTime(new Date(1234));
        Crawler engine=new Crawler();set(engine,"executionRecordService",records(record));
        CrawlerContext context=new CrawlerContext();register(engine,"run",context);
        assertTrue(engine.pauseExecution("run"));assertTrue(context.isPaused());
        assertEquals("PAUSED",record.getStatus());assertEquals("PAUSED",engine.executionProgress("run").get("state"));
        assertTrue(engine.unpauseExecution("run"));assertEquals("RUNNING",record.getStatus());assertFalse(context.isPaused());
        assertEquals(new Date(1234),record.getStartTime());
    }
    @Test void cancelledContextRejectsLatePauseAndResume()throws Exception {
        ExecutionRecord record=new ExecutionRecord();record.setId("run");record.setStatus("RUNNING");
        Crawler engine=new Crawler();set(engine,"executionRecordService",records(record));
        CrawlerContext context=new CrawlerContext();register(engine,"run",context);
        assertTrue(engine.pauseExecution("run"));assertTrue(engine.cancelExecution("run"));
        assertFalse(engine.pauseExecution("run"));assertFalse(engine.unpauseExecution("run"));
        assertFalse(context.isPaused());assertEquals("PAUSED",engine.executionProgress("run").get("state"));
    }
    @Test void persistedTerminalStateCannotBeReactivatedByLateControls()throws Exception {
        ExecutionRecord record=new ExecutionRecord();record.setId("run");record.setStatus("CANCELLED");
        Crawler engine=new Crawler();set(engine,"executionRecordService",records(record));
        register(engine,"run",new CrawlerContext());
        engine.pauseExecution("run");engine.unpauseExecution("run");
        assertEquals("CANCELLED",record.getStatus());
    }
    @Test void activeProgressDoesNotReplacePauseAndTerminalProgressIsIgnored() {
        ExecutionRecord record=new ExecutionRecord();record.setId("run");record.setStatus("PAUSED");
        ExecutionRecordService service=records(record);
        service.progress("run",3,"[]");assertEquals("PAUSED",record.getStatus());assertEquals(3,record.getOutputCount());
        record.setStatus("CANCELLED");service.progress("run",4,"[]");
        assertEquals("CANCELLED",record.getStatus());assertEquals(3,record.getOutputCount());
        service.failIfActive("run","late failure");assertEquals("CANCELLED",record.getStatus());
    }
    @Test void crossInstanceCommandsPersistTheOwningEnginesState()throws Exception {
        ExecutionRecord record=new ExecutionRecord();record.setId("run");record.setStatus("RUNNING");
        Crawler engine=new Crawler();set(engine,"executionRecordService",records(record));
        CrawlerContext context=new CrawlerContext();register(engine,"run",context);
        var action=new java.util.concurrent.atomic.AtomicReference<String>("pause");
        var jdbc=new org.springframework.jdbc.core.JdbcTemplate(){
            @Override public <T>T queryForObject(String sql,Class<T> type){return type.cast(1000L);}
            @Override public List<Map<String,Object>> queryForList(String sql,Object...args){
                return action.get()==null?List.of():List.of(Map.of("id","slot","execution_id","run","requested_action",action.get()));
            }
            @Override public int update(String sql,Object...args){if(sql.contains("requested_action=null"))action.set(null);return 1;}
        };
        @SuppressWarnings("unchecked")
        var provider=(org.springframework.beans.factory.ObjectProvider<Crawler>)Proxy.newProxyInstance(
            getClass().getClassLoader(),new Class<?>[]{org.springframework.beans.factory.ObjectProvider.class},(p,m,a)->engine);
        ClusterAdmissionService cluster=new ClusterAdmissionService(jdbc,provider,1);set(cluster,"ready",true);
        cluster.commands();assertEquals("PAUSED",record.getStatus());assertNull(action.get());
        action.set("unpause");cluster.commands();assertEquals("RUNNING",record.getStatus());assertNull(action.get());
        action.set("pause");cluster.commands();assertEquals("PAUSED",record.getStatus());
        action.set("cancel");cluster.commands();assertFalse(context.isRunning());assertFalse(context.isPaused());
        record.setStatus("CANCELLED");action.set("unpause");cluster.commands();assertEquals("CANCELLED",record.getStatus());
    }
    @Test void remoteMetadataReadsExecutionStatusWithoutChangingAdmissionLifecycle()throws Exception {
        var jdbc=new org.springframework.jdbc.core.JdbcTemplate(){
            @Override public List<Map<String,Object>> queryForList(String sql){
                assertTrue(sql.contains("coalesce(r.status,q.state) as state"));
                assertTrue(sql.contains("left join sp_execution_record"));
                return List.of(Map.of("id","run","state","PAUSED"));
            }
        };
        ExecutionQueueJournal journal=new ExecutionQueueJournal(jdbc);set(journal,"ready",true);
        assertEquals("PAUSED",journal.metadata().get(0).get("state"));
    }

    @Test void cancellationProgressWaitsForOutputStorageAndDurableFinish()throws Exception {
        for(String initial:List.of("RUNNING","PAUSED")) {
            ExecutionRecord record=new ExecutionRecord();record.setId("run");record.setStatus(initial);
            Crawler engine=new Crawler();set(engine,"executionRecordService",records(record));
            CrawlerContext context=new CrawlerContext();context.setPaused("PAUSED".equals(initial));register(engine,"run",context);
            var saving=new java.util.concurrent.CountDownLatch(1);var release=new java.util.concurrent.CountDownLatch(1);
            set(engine,"executionOutputService",new ExecutionOutputService(null){
                @Override public boolean saveOutputs(String id,String flow,List<com.crawler.flow.model.CrawlerOutput> rows){
                    saving.countDown();
                    try{assertTrue(release.await(3,java.util.concurrent.TimeUnit.SECONDS));}
                    catch(InterruptedException e){Thread.currentThread().interrupt();throw new IllegalStateException(e);}
                    return true;
                }
            });
            assertTrue(engine.cancelExecution("run"));assertFalse(context.isRunning());
            assertEquals(initial,record.getStatus());assertEquals(initial,engine.executionProgress("run").get("state"));
            var finish=Crawler.class.getDeclaredMethod("finishRecord",String.class,CrawlerContext.class,Exception.class,String.class,String.class,String.class);
            finish.setAccessible(true);
            var worker=java.util.concurrent.Executors.newSingleThreadExecutor();
            try {
                var result=worker.submit(()->{try{return finish.invoke(engine,"run",context,null,"flow","flow",null);}catch(Exception e){throw new IllegalStateException(e);}});
                assertTrue(saving.await(2,java.util.concurrent.TimeUnit.SECONDS));
                assertEquals(initial,record.getStatus());assertEquals(initial,engine.executionProgress("run").get("state"));
                release.countDown();result.get(3,java.util.concurrent.TimeUnit.SECONDS);
                assertEquals("CANCELLED",record.getStatus());assertEquals("CANCELLED",engine.executionProgress("run").get("state"));
                assertFalse(engine.pauseExecution("run"));assertFalse(engine.unpauseExecution("run"));
            } finally {release.countDown();worker.shutdownNow();}
        }
    }

    @Test void cancellationDoesNotAdvertiseTerminalStateWhenRecordFinishFails()throws Exception {
        ExecutionRecord record=new ExecutionRecord();record.setId("run");record.setStatus("PAUSED");
        Crawler engine=new Crawler();
        set(engine,"executionRecordService",new ExecutionRecordService(null){
            @Override public ExecutionRecord get(String id){return record;}
            @Override public void finish(String id,String state,int count,String error,List<com.crawler.flow.model.CrawlerOutput> outputs,String category,String snapshot,String timings){
                throw new IllegalStateException("record storage unavailable");
            }
        });
        CrawlerContext context=new CrawlerContext();context.setPaused(true);register(engine,"run",context);
        assertTrue(engine.cancelExecution("run"));assertFalse(context.isRunning());
        var finish=Crawler.class.getDeclaredMethod("finishRecord",String.class,CrawlerContext.class,Exception.class,String.class,String.class,String.class);
        finish.setAccessible(true);finish.invoke(engine,"run",context,null,"flow","flow",null);
        assertEquals("PAUSED",record.getStatus());assertEquals("PAUSED",engine.executionProgress("run").get("state"));
    }

    @Test void taskCenterUsesDurableStateAfterEngineContextIsRemoved()throws Exception {
        ExecutionRecord record=new ExecutionRecord();record.setId("run");
        var entered=new java.util.concurrent.CountDownLatch(1);var release=new java.util.concurrent.CountDownLatch(1);
        Crawler engine=new Crawler(){
            @Override public List<com.crawler.flow.model.CrawlerOutput> runReserved(com.crawler.flow.core.model.CrawlerFlow flow,Map<String,Object> variables,String trigger,String id){
                entered.countDown();try{release.await(3,java.util.concurrent.TimeUnit.SECONDS);}catch(InterruptedException e){Thread.currentThread().interrupt();}return List.of();
            }
        };
        var records=new ExecutionRecordService(null){
            @Override public String start(String flow,String name,String trigger){return "run";}
            @Override public void transition(String id,String state,String message){record.setStatus(state);}
            @Override public ExecutionRecord get(String id){return record;}
        };
        var flows=(com.crawler.flow.core.repository.CrawlerFlowRepository)Proxy.newProxyInstance(getClass().getClassLoader(),new Class<?>[]{com.crawler.flow.core.repository.CrawlerFlowRepository.class},(p,m,a)->m.getReturnType()==int.class?1:null);
        var queue=new ExecutionQueueService(engine,records,flows,1,1,false,"UTC","skip");
        try {
            queue.submit(new com.crawler.flow.core.model.CrawlerFlow("flow","flow"),"MANUAL",null);
            assertTrue(entered.await(2,java.util.concurrent.TimeUnit.SECONDS));
            for(String state:List.of("PAUSED","CANCELLED","SUCCESS")) {
                record.setStatus(state);
                var item=(Map<?,?>)((List<?>)queue.snapshot(id->true).get("items")).get(0);
                assertEquals(state,item.get("state"));assertEquals(state,record.getStatus());
            }
        } finally {release.countDown();queue.close();}
    }

}
