package com.crawler.flow.core.service;

import static org.junit.jupiter.api.Assertions.*;
import java.lang.reflect.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import com.crawler.flow.core.Crawler;
import com.crawler.flow.core.job.CrawlerJobManager;
import com.crawler.flow.core.model.*;
import com.crawler.flow.core.repository.*;
import com.crawler.flow.model.CrawlerOutput;
import org.junit.jupiter.api.Test;

class ExecutionReliabilityTest {
 static void set(Object target,String name,Object value)throws Exception{Field f=target.getClass().getDeclaredField(name);f.setAccessible(true);f.set(target,value);}
 @SuppressWarnings("unchecked") static <T>T proxy(Class<T> c,InvocationHandler h){return (T)Proxy.newProxyInstance(c.getClassLoader(),new Class<?>[]{c},h);}
 @Test void failedScheduleNeverMarksFlowEnabled()throws Exception{
  AtomicBoolean update=new AtomicBoolean();CrawlerFlow flow=new CrawlerFlow("f","demo");flow.setCron("0 * * * * ?");
  CrawlerFlowRepository repo=proxy(CrawlerFlowRepository.class,(p,m,a)->{if(m.getName().equals("findById"))return Optional.of(flow);if(m.getName().equals("resetCrawlerStatus")){update.set(true);return 1;}return null;});
  CrawlerFlowService service=new CrawlerFlowService();set(service,"repository",repo);set(service,"crawlerJobManager",new CrawlerJobManager(){@Override public boolean addJob(CrawlerFlow f){return false;}@Override public boolean remove(String id){return true;}});
  assertThrows(IllegalStateException.class,()->service.start("f"));assertFalse(update.get());
 }
 @Test void failedScheduleRemovalDoesNotUpdateState()throws Exception{
  AtomicBoolean update=new AtomicBoolean();CrawlerFlowRepository repo=proxy(CrawlerFlowRepository.class,(p,m,a)->{if(m.getName().equals("resetCrawlerStatus")){update.set(true);return 1;}return null;});
  CrawlerFlowService service=new CrawlerFlowService();set(service,"repository",repo);set(service,"crawlerJobManager",new CrawlerJobManager(){@Override public boolean remove(String id){return false;}});
  assertThrows(IllegalStateException.class,()->service.start("f"));assertThrows(IllegalStateException.class,()->service.stop("f"));assertFalse(update.get());
 }

 @Test void outputPersistenceFailureDoesNotReportSuccess()throws Exception{
  Crawler engine=new Crawler();AtomicReference<String> status=new AtomicReference<>(),category=new AtomicReference<>();
  ExecutionOutputService outputs=new ExecutionOutputService(null){@Override public boolean saveOutputs(String id,String flow,List<CrawlerOutput> out){return false;}};
  ExecutionRecordService records=new ExecutionRecordService(null){@Override public void finish(String id,String state,int count,String error,List<CrawlerOutput> out,String failure,String snapshot,String timings){status.set(state);category.set(failure);assertTrue(error.contains("保存失败"));}};
  set(engine,"executionOutputService",outputs);set(engine,"executionRecordService",records);
  com.crawler.flow.context.CrawlerContext context=new com.crawler.flow.context.CrawlerContext();context.addOutput(new CrawlerOutput());
  Method finish=Crawler.class.getDeclaredMethod("finishRecord",String.class,com.crawler.flow.context.CrawlerContext.class,Exception.class,String.class,String.class,String.class);finish.setAccessible(true);finish.invoke(engine,"r",context,null,"f","Flow",null);
  assertEquals("PARTIALLY_SUCCEEDED",status.get());assertEquals("OUTPUT_STORAGE",category.get());
 }

 @Test void duplicateQueueReusesRecordAndQueuedCancellationPreventsRun()throws Exception{
  CountDownLatch entered=new CountDownLatch(1),release=new CountDownLatch(1);AtomicInteger runs=new AtomicInteger();AtomicInteger ids=new AtomicInteger();Map<String,ExecutionRecord> saved=new ConcurrentHashMap<>();
  ExecutionRecordService records=new ExecutionRecordService(null){
   @Override public String start(String flow,String name,String trigger){String id="record"+ids.incrementAndGet();ExecutionRecord r=new ExecutionRecord();r.setId(id);saved.put(id,r);return id;}
   @Override public void transition(String id,String state,String msg){saved.get(id).setStatus(state);}
   @Override public void failIfActive(String id,String msg){saved.get(id).setStatus("FAILED");}
   @Override public ExecutionRecord get(String id){return saved.get(id);}
  };
  Crawler engine=new Crawler(){@Override public List<CrawlerOutput> runReserved(CrawlerFlow f,Map<String,Object> v,String type,String id){runs.incrementAndGet();entered.countDown();try{release.await(3,TimeUnit.SECONDS);}catch(InterruptedException e){Thread.currentThread().interrupt();}return List.of();}};
  CrawlerFlowRepository flows=proxy(CrawlerFlowRepository.class,(p,m,a)->m.getReturnType()==int.class?1:null);
  ExecutionQueueService queue=new ExecutionQueueService(engine,records,flows,1,1,true,"UTC","skip");
  try{
   CrawlerFlow one=new CrawlerFlow("one","One"),two=new CrawlerFlow("two","Two");Map<String,Object> first=queue.submit(one,"MANUAL",null);assertTrue(entered.await(2,TimeUnit.SECONDS));
   Map<String,Object> duplicate=queue.submit(one,"MANUAL",null);assertEquals(first.get("executionId"),duplicate.get("executionId"));assertEquals(true,duplicate.get("reused"));
   Map<String,Object> second=queue.submit(two,"MANUAL",null);assertEquals("QUEUED",second.get("state"));
   assertThrows(IllegalStateException.class,()->queue.submit(new CrawlerFlow("third","Third"),"MANUAL",null));
   assertTrue(queue.cancel((String)second.get("executionId")));assertEquals("CANCELLED",saved.get(second.get("executionId")).getStatus());
   assertEquals(1,((List<?>)queue.snapshot(id->id.equals("one")).get("items")).size());assertEquals(0,((List<?>)queue.snapshot(id->false).get("items")).size());
   assertEquals(2,ids.get());assertEquals(1,runs.get());
  }finally{release.countDown();queue.close();}
 }
 @Test void storageStatusDistinguishesEmptyUnavailablePartialAndSaved()throws Exception{
  ExecutionRecordRepository repo=proxy(ExecutionRecordRepository.class,(p,m,a)->null);
  ExecutionRecordService service=new ExecutionRecordService(repo);
  ExecutionOutputRepository outputs=proxy(ExecutionOutputRepository.class,(p,m,a)->switch((String)a[0]){case "saved"->20L;case "partial"->10L;default->0L;});set(service,"outputs",outputs);
  List<ExecutionRecord> list=new ArrayList<>();for(String id:List.of("saved","partial","old","empty","running","error")){ExecutionRecord r=new ExecutionRecord();r.setId(id);r.setStatus(id.equals("running")?"RUNNING":"SUCCESS");r.setOutputCount(id.equals("empty")?0:20);if(id.equals("error"))r.setFailureCategory("OUTPUT_STORAGE");list.add(r);}
  service.markStorage(list);assertEquals(List.of("SAVED","TRUNCATED","UNAVAILABLE","EMPTY","PENDING","FAILED"),list.stream().map(ExecutionRecord::getStorageStatus).toList());
 }
 @Test void completedExecutionCanReadOutputsFromCurrentSecond()throws Exception{
  long now=System.currentTimeMillis(),second=Math.floorDiv(now,1000)*1000;
  ExecutionRecord record=new ExecutionRecord();record.setId("done");record.setEndTime(new Date(now));
  ExecutionRecordRepository records=proxy(ExecutionRecordRepository.class,(p,m,a)->Optional.of(record));
  var rows=new ArrayList<ExecutionOutput>();rows.add(IncrementalExportTest.row("row","done",0,second));
  ExecutionOutputService outputs=new ExecutionOutputService(IncrementalExportTest.fakeRepository(rows));set(outputs,"executionRecords",records);
  assertEquals(1L,outputs.query("done",null,1,20,null,null).get("total"));
 }

 @Test void statisticsUseInclusiveCalendarDays()throws Exception{
  Method m=ExecutionRecordService.class.getDeclaredMethod("fromDays",Integer.class);m.setAccessible(true);
  Date result=(Date)m.invoke(null,7);java.time.ZoneId zone=java.time.ZoneId.systemDefault();assertEquals(java.time.LocalDate.now(zone).minusDays(6).atStartOfDay(zone).toInstant(),result.toInstant());
 }
}
