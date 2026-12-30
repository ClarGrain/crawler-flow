package org.crawler.flow.core.service;

import static org.junit.jupiter.api.Assertions.*;
import java.lang.reflect.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import org.crawler.flow.core.Crawler;
import org.crawler.flow.core.model.*;
import org.crawler.flow.core.repository.*;
import org.crawler.flow.model.CrawlerOutput;
import org.junit.jupiter.api.Test;

class QueuePolicyUpgradeTest {
    static void set(Object target,String name,Object value)throws Exception {
        Field f=target.getClass().getDeclaredField(name);f.setAccessible(true);f.set(target,value);
    }
    static class Fixture implements AutoCloseable {
        final CountDownLatch entered=new CountDownLatch(1),release=new CountDownLatch(1),finished=new CountDownLatch(3);
        final List<String> order=new CopyOnWriteArrayList<>();
        final AtomicInteger ids=new AtomicInteger(),cancelled=new AtomicInteger();
        final AtomicReference<String> message=new AtomicReference<>();
        final ExecutionQueueService queue;
        final ExecutionRecordService records=new ExecutionRecordService(null){
            public String start(String f,String n,String t){return "r"+ids.incrementAndGet();}
            public void transition(String id,String state,String error){if(error!=null)message.set(error);}
            public void failIfActive(String id,String error){message.set(error);}
            @Override public ExecutionRecord get(String id){ExecutionRecord r=new ExecutionRecord();r.setId(id);r.setFlowId("external-flow");r.setFlowName("External");r.setTriggerType("REST");return r;}
        };
        Fixture(){
            Crawler engine=new Crawler(){
                @Override public List<CrawlerOutput> runReserved(CrawlerFlow f,Map<String,Object> v,String t,String id){order.add(f.getId());entered.countDown();if(f.getId().equals("one"))try{release.await(2,TimeUnit.SECONDS);}catch(InterruptedException e){Thread.currentThread().interrupt();}return List.of();}
                @Override public Map<String,Object> executionProgress(String id){return (id.equals("r1")||id.equals("external"))?Map.of("state","RUNNING"):Map.of();}
                @Override public boolean cancelExecution(String id){cancelled.incrementAndGet();release.countDown();return true;}
                @Override public Set<String> activeExecutionIds(){return Set.of("external");}
            };
            CrawlerFlowRepository flows=(CrawlerFlowRepository)Proxy.newProxyInstance(getClass().getClassLoader(),new Class[]{CrawlerFlowRepository.class},(p,m,a)->{finished.countDown();return 1;});
            queue=new ExecutionQueueService(engine,records,flows,1,5,true,"UTC","skip");
        }
        Map<String,Object> submit(String id){return queue.submit(new CrawlerFlow(id,id),"MANUAL",null);}
        @Override public void close(){release.countDown();queue.close();}
    }
    @Test void waitingTaskCanMoveToHeadOnlyForAllowedFlow()throws Exception {
        try(Fixture f=new Fixture()){
            f.submit("one");assertTrue(f.entered.await(1,TimeUnit.SECONDS));
            f.submit("two");String third=(String)f.submit("three").get("executionId");
            assertThrows(IllegalArgumentException.class,()->f.queue.prioritize(third,id->false));
            assertTrue(f.queue.prioritize(third,id->true));
            f.release.countDown();assertTrue(f.finished.await(2,TimeUnit.SECONDS));
            assertEquals(List.of("one","three","two"),f.order);
        }
    }
    @Test void externalEntryDoesNotConsumeAdmissionQueueCapacity()throws Exception {
        try(Fixture f=new Fixture()){
            f.submit("one");assertTrue(f.entered.await(1,TimeUnit.SECONDS));f.submit("two");
            Map<String,Object> data=f.queue.snapshot(id->true);
            assertEquals(2L,data.get("active"));assertEquals(1L,data.get("queued"));
            assertEquals(1L,data.get("otherActive"));assertEquals(2L,data.get("totalActive"));
            assertEquals("MANUAL,SCHEDULED,REST,PARAMETER,RESUME",data.get("admissionScope"));
        }
    }
    @Test void timeoutDefaultsDisabledAndConfiguredTimeoutCancelsEngine()throws Exception {
        try(Fixture f=new Fixture()){
            f.submit("one");assertTrue(f.entered.await(1,TimeUnit.SECONDS));
            f.queue.checkTimeouts(System.currentTimeMillis()+100000);assertEquals(0,f.cancelled.get());
            set(f.queue,"taskTimeoutMillis",1L);
            f.queue.checkTimeouts(System.currentTimeMillis()+100000);assertEquals(1,f.cancelled.get());
            for(int i=0;i<100&&f.message.get()==null;i++)Thread.sleep(5);
            assertNotNull(f.message.get());assertTrue(f.message.get().contains("执行超时"));
        }
    }
}
