package com.crawler.flow.core.service;

import static org.junit.jupiter.api.Assertions.*;
import java.lang.reflect.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import com.crawler.flow.core.Crawler;
import com.crawler.flow.core.model.*;
import com.crawler.flow.core.repository.*;
import com.crawler.flow.model.CrawlerOutput;
import org.junit.jupiter.api.Test;

class ExecutionAdmissionCompletionTest {
 static <T>T proxy(Class<T> type,InvocationHandler h){return type.cast(Proxy.newProxyInstance(type.getClassLoader(),new Class<?>[]{type},h));}
 static void set(Object object,String key,Object value)throws Exception{Field f=object.getClass().getDeclaredField(key);f.setAccessible(true);f.set(object,value);}
 static ExecutionRecordService records(AtomicInteger ids){return new ExecutionRecordService(null){
  public String start(String f,String n,String t){return "r"+ids.incrementAndGet();}
  public void transition(String id,String status,String message){}
  public void failIfActive(String id,String message){}
 };}
 @Test void restoredWaitingTaskUsesOriginalIdSnapshotAndParameters()throws Exception{
  AtomicInteger ids=new AtomicInteger();CountDownLatch done=new CountDownLatch(1);AtomicReference<String> got=new AtomicReference<>();
  Crawler engine=new Crawler(){
   public List<CrawlerOutput> runReserved(CrawlerFlow f,Map<String,Object> v,String trigger,String id){got.set(id+":"+f.getXml()+":"+v.get("n"));done.countDown();return List.of();}
  };
  CrawlerFlowRepository flows=proxy(CrawlerFlowRepository.class,(p,m,a)->m.getName().equals("findById")?Optional.of(new CrawlerFlow("f","live name")):1);
  ExecutionQueueService queue=new ExecutionQueueService(engine,records(ids),flows,1,4,false,"UTC","skip");
  ExecutionQueueJournal journal=new ExecutionQueueJournal(null){
   public List<Map<String,Object>> recover(){return List.of(Map.of("id","saved-id","flow_id","f","flow_xml","saved-xml","flow_name","saved-name","variables_json","{\"n\":4}","trigger_type","REST"));}
   public boolean claim(String id){return true;}
   public void complete(String id){}
  };
  try{set(queue,"journal",journal);queue.restoreWaiting();assertTrue(done.await(2,TimeUnit.SECONDS));assertEquals("saved-id:saved-xml:4",got.get());assertEquals(0,ids.get());}
  finally{queue.close();}
 }
 @Test void synchronousEntriesHaveBoundedSharedAdmissionAndKeepParameters()throws Exception{
  AtomicInteger ids=new AtomicInteger(),concurrent=new AtomicInteger(),max=new AtomicInteger();CountDownLatch started=new CountDownLatch(1),release=new CountDownLatch(1);
  Crawler engine=new Crawler(){
   public List<CrawlerOutput> runReserved(CrawlerFlow f,Map<String,Object> v,String trigger,String id){
    int n=concurrent.incrementAndGet();max.accumulateAndGet(n,Math::max);started.countDown();
    try{release.await(2,TimeUnit.SECONDS);assertEquals("value",v.get("key"));return List.of();}
    catch(InterruptedException e){Thread.currentThread().interrupt();throw new IllegalStateException(e);}
    finally{concurrent.decrementAndGet();}
   }
  };
  CrawlerFlowRepository flows=proxy(CrawlerFlowRepository.class,(p,m,a)->1);
  ExecutionQueueService queue=new ExecutionQueueService(engine,records(ids),flows,1,1,false,"UTC","skip");
  ExecutorService callers=Executors.newFixedThreadPool(2);
  try{
   Future<?> first=callers.submit(()->queue.runSync(new CrawlerFlow("first","first"),Map.of("key","value"),"REST"));
   assertTrue(started.await(1,TimeUnit.SECONDS));
   Future<?> second=callers.submit(()->queue.runSync(new CrawlerFlow("second","second"),Map.of("key","value"),"MANUAL"));
   for(int i=0;i<100&&ids.get()<2;i++)Thread.sleep(5);
   assertThrows(IllegalStateException.class,()->queue.submit(new CrawlerFlow("third","third"),"SCHEDULED",null));
   release.countDown();first.get(2,TimeUnit.SECONDS);second.get(2,TimeUnit.SECONDS);assertEquals(1,max.get());
  }finally{release.countDown();queue.close();callers.shutdownNow();}
 }
}
