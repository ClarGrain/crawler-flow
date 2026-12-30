package com.crawler.flow.core.service;

import static org.junit.jupiter.api.Assertions.*;
import java.lang.reflect.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.concurrent.locks.ReentrantLock;
import com.crawler.flow.core.Crawler;
import com.crawler.flow.core.model.*;
import com.crawler.flow.core.repository.CrawlerFlowRepository;
import com.crawler.flow.model.CrawlerOutput;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.*;
import org.springframework.transaction.interceptor.*;
import org.springframework.transaction.support.*;

class DistributedSubmissionRegressionTest {
    static void set(Object bean,String name,Object value)throws Exception{Field f=bean.getClass().getDeclaredField(name);f.setAccessible(true);f.set(bean,value);}
    static class Store extends JdbcTemplate {
        final ReentrantLock transaction=new ReentrantLock();
        final Map<String,String> requests=new ConcurrentHashMap<>();
        final Map<String,Map<String,Object>> queue=new ConcurrentHashMap<>();
        final AtomicInteger ids=new AtomicInteger(),runs=new AtomicInteger();
        final Map<String,Map<String,Object>> records=new ConcurrentHashMap<>();
        final CountDownLatch reused=new CountDownLatch(1);
        final CountDownLatch entered=new CountDownLatch(1),release=new CountDownLatch(1);
        @Override public <T>T queryForObject(String sql,Class<T> type){return type.cast(Long.valueOf(1000));}
        @Override public List<Map<String,Object>> queryForList(String sql,Object...a){
            if(sql.contains("sp_execution_request")){
                String value=requests.get(String.valueOf(a[0]));return List.of(Collections.singletonMap("execution_id",value==null||value.isEmpty()?null:value));
            }
            if(sql.contains("sp_execution_queue")){reused.countDown();return queue.containsKey(String.valueOf(a[0]))?List.of(queue.get(String.valueOf(a[0]))):List.of();}
            if(sql.contains("sp_execution_record"))return records.containsKey(String.valueOf(a[0]))?List.of(records.get(String.valueOf(a[0]))):List.of();
            if(sql.contains("sp_execution_output"))return List.of(Map.of("node_id","output","node_name","输出","data_json","{\"number\":7}"));
            return List.of();
        }
        @Override public int update(String sql,Object...a){
            if(sql.contains("insert into sp_execution_request")){requests.putIfAbsent(String.valueOf(a[0]),"");return 1;}
            if(sql.startsWith("update sp_execution_request")){requests.put(String.valueOf(a[1]),String.valueOf(a[0]));return 1;}
            if(sql.startsWith("delete from sp_execution_request")){requests.entrySet().removeIf(e->e.getValue().equals(a[0]));return 1;}
            if(sql.contains("insert into sp_execution_queue")){queue.put(String.valueOf(a[0]),new ConcurrentHashMap<>(Map.of("id",a[0],"state","QUEUED")));return 1;}
            if(sql.startsWith("update sp_execution_queue set state='RUNNING'")){var row=queue.get(String.valueOf(a[2]));if(row==null||!"QUEUED".equals(row.get("state")))return 0;row.put("state","RUNNING");return 1;}
            if(sql.startsWith("delete from sp_execution_queue"))return queue.remove(String.valueOf(a[0]))==null?0:1;
            return 1;
        }
        ExecutionQueueJournal journal(){
            var manager=new AbstractPlatformTransactionManager(){
                protected Object doGetTransaction(){return new Object();}
                protected void doBegin(Object transaction,TransactionDefinition definition){Store.this.transaction.lock();}
                protected void doCommit(DefaultTransactionStatus status){Store.this.transaction.unlock();}
                protected void doRollback(DefaultTransactionStatus status){Store.this.transaction.unlock();}
            };
            var source=new NameMatchTransactionAttributeSource();var attribute=new RuleBasedTransactionAttribute();
            source.addTransactionalMethod("reserve",attribute);
            ProxyFactory proxy=new ProxyFactory(new ExecutionQueueJournal(this));proxy.setProxyTargetClass(true);
            proxy.addAdvice(new TransactionInterceptor(manager,source));
            return (ExecutionQueueJournal)proxy.getProxy();
        }
        ExecutionQueueService queue()throws Exception{
            Crawler engine=new Crawler(){public List<CrawlerOutput> runReserved(CrawlerFlow flow,Map<String,Object> vars,String trigger,String id){runs.incrementAndGet();entered.countDown();try{release.await(4,TimeUnit.SECONDS);}catch(InterruptedException e){Thread.currentThread().interrupt();}
                records.get(id).put("output_count",1);records.get(id).put("status","SUCCESS");
                CrawlerOutput out=new CrawlerOutput();out.addOutput("number",7);return List.of(out);}};
            ExecutionRecordService records=new ExecutionRecordService(null){public String start(String flow,String name,String trigger){String id="record"+ids.incrementAndGet();Store.this.records.put(id,new ConcurrentHashMap<>(Map.of("status","RUNNING")));return id;}public void transition(String id,String state,String message){Store.this.records.get(id).put("status",state);}public void failIfActive(String id,String message){Store.this.records.get(id).put("status","FAILED");}};
            CrawlerFlowRepository flows=(CrawlerFlowRepository)Proxy.newProxyInstance(getClass().getClassLoader(),new Class[]{CrawlerFlowRepository.class},(p,m,a)->m.getReturnType()==int.class?1:null);
            var service=new ExecutionQueueService(engine,records,flows,1,4,false,"UTC","skip");set(service,"journal",journal());return service;
        }
    }
    @Test void twoIndependentJvmsReuseOneDatabaseReservation()throws Exception{
        Store store=new Store();var first=store.queue();var second=store.queue();var flow=new CrawlerFlow("same-flow","demo");flow.setXml("<mxGraphModel/>");
        try{
            var a=first.submit(flow,"MANUAL",null,new LinkedHashMap<>(Map.of("p",1,"q",2)));
            assertTrue(store.entered.await(2,TimeUnit.SECONDS));
            var b=second.submit(flow,"REST",null,new TreeMap<>(Map.of("q",2,"p",1)));
            assertEquals(a.get("executionId"),b.get("executionId"));assertEquals(true,b.get("reused"));assertEquals(1,store.ids.get());assertEquals(1,store.runs.get());
        }finally{store.release.countDown();first.close();second.close();}
    }
    @Test void trialAndFormalSubmissionsWithIdenticalParametersNeverShareAnExecution() throws Exception {
        Store store=new Store();
        var first=store.queue();
        var second=store.queue();
        var flow=new CrawlerFlow("same-flow","demo");
        flow.setXml("<mxGraphModel/>");
        Map<String,Object> params=Map.of("__limit",10,"__trial",true);
        try {
            var sample=first.submit(flow,"TEST",null,params);
            assertTrue(store.entered.await(2,TimeUnit.SECONDS));
            var production=first.submit(flow,"MANUAL",null,params);
            assertNotEquals(sample.get("executionId"),production.get("executionId"));
            var duplicate=second.submit(flow,"REST",null,params);
            assertEquals(production.get("executionId"),duplicate.get("executionId"));
            assertEquals(2,store.ids.get());
        } finally {store.release.countDown();first.close();second.close();}
    }

    @Test void synchronousDuplicateOnAnotherInstanceReturnsOriginalStoredRows()throws Exception{
        Store store=new Store();var first=store.queue();var second=store.queue();var clients=Executors.newSingleThreadExecutor();
        var flow=new CrawlerFlow("same-flow","demo");flow.setXml("<mxGraphModel/>");
        try{
            first.submit(flow,"MANUAL",null,Map.of("p",1));assertTrue(store.entered.await(2,TimeUnit.SECONDS));
            Future<List<CrawlerOutput>> duplicate=clients.submit(()->second.runSync(flow,Map.of("p",1),"REST"));
            assertTrue(store.reused.await(2,TimeUnit.SECONDS));store.release.countDown();
            List<CrawlerOutput> outputs=duplicate.get(3,TimeUnit.SECONDS);
            assertEquals(List.of("number"),outputs.get(0).getOutputNames());assertEquals(List.of(7),outputs.get(0).getValues());
            assertEquals(1,store.ids.get());assertEquals(1,store.runs.get());
        }finally{store.release.countDown();clients.shutdownNow();first.close();second.close();}
    }
    @Test void requestIdentityIsOrderIndependentButFlowAndValueSensitive(){
        var journal=new ExecutionQueueJournal(null);
        assertEquals(journal.requestKey("flow",new LinkedHashMap<>(Map.of("a",1,"b",Map.of("x",2,"y",3)))),journal.requestKey("flow",new TreeMap<>(Map.of("b",Map.of("y",3,"x",2),"a",1))));
        assertNotEquals(journal.requestKey("one",Map.of("a",1)),journal.requestKey("two",Map.of("a",1)));
        assertNotEquals(journal.requestKey("one",Map.of("a",1)),journal.requestKey("one",Map.of("a",2)));
    }
    @Test void expiredLegacyLeaseIsRejectedBeforeAdmission()throws Exception{
        var engine=new Crawler();AtomicBoolean entered=new AtomicBoolean();
        var checkpoint=new ExecutionCheckpoint();checkpoint.setId("cp");
        var admission=new ExecutionQueueService(engine,new ExecutionRecordService(null),null,1,1,false,"UTC","skip"){
            @Override public AutoCloseable enter(){entered.set(true);return ()->{};}
        };
        var checkpoints=new CheckpointService(null){@Override public boolean ownsLiveLease(String id,String owner,Long token){return false;}};
        set(engine,"admission",admission);set(engine,"checkpointService",checkpoints);
        try{assertEquals(true,engine.resumeCheckpoint(checkpoint,"restart","old",1L).get("leaseUnavailable"));assertFalse(entered.get());}
        finally{admission.close();}
    }
    @Test void checkpointLeaseIsAcquiredOnlyAfterAdmission()throws Exception{
        List<String> order=new CopyOnWriteArrayList<>();var engine=new Crawler();
        var checkpoint=new ExecutionCheckpoint();checkpoint.setId("cp");checkpoint.setFlowId("flow");checkpoint.setFlowName("demo");checkpoint.setFlowXml("<mxGraphModel><root/></mxGraphModel>");
        var admission=new ExecutionQueueService(engine,new ExecutionRecordService(null),null,1,1,false,"UTC","skip"){
            @Override public AutoCloseable enter(){order.add("admission");return ()->order.add("released");}
        };
        var checkpoints=new CheckpointService(null){
            @Override public Long acquireLease(String id,String owner){order.add("lease");return null;}
            @Override public boolean releaseLease(String id,String owner,Long token){return true;}
        };
        set(engine,"admission",admission);set(engine,"checkpointService",checkpoints);
        try{var result=engine.resumeCheckpoint(checkpoint,"restart","owner",null);assertEquals(List.of("admission","lease","released"),order);assertEquals(true,result.get("leaseUnavailable"));}
        finally{admission.close();}
    }
}
