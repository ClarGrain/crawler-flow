package com.crawler.flow.core.service;

import static org.junit.jupiter.api.Assertions.*;
import java.lang.reflect.*;
import java.sql.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.concurrent.locks.ReentrantLock;
import javax.sql.DataSource;
import com.crawler.flow.core.Crawler;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;

/** Two service objects compete through the same transaction-capable mock database. No network. */
class ClusterAdmissionServiceTest {
 static <T>T proxy(Class<T> type,InvocationHandler handler){
  return type.cast(Proxy.newProxyInstance(type.getClassLoader(),new Class<?>[]{type},handler));
 }
 static Object primitive(Class<?> t){
  if(t==boolean.class)return false;if(t==int.class)return 0;if(t==long.class)return 0L;return null;
 }
 static class Database {
  final ReentrantLock mutex=new ReentrantLock(true);
  final Map<String,Map<String,Object>> rows=new ConcurrentHashMap<>();
  volatile long now=1000000;
  Database(){rows.put("global",new HashMap<>(Map.of("lease",0L)));}
  DataSource source(){return proxy(DataSource.class,(p,m,a)->m.getName().equals("getConnection")?connection():primitive(m.getReturnType()));}
  Connection connection(){
   AtomicBoolean locked=new AtomicBoolean();
   return proxy(Connection.class,(p,m,a)->{
    switch(m.getName()){
     case "getAutoCommit":return true;
     case "prepareStatement":return statement((String)a[0],locked);
     case "commit":case "rollback":case "close":if(locked.getAndSet(false))mutex.unlock();return null;
     default:return primitive(m.getReturnType());
    }
   });
  }
  PreparedStatement statement(String sql,AtomicBoolean locked){
   Map<Integer,Object> args=new HashMap<>();
   return proxy(PreparedStatement.class,(p,m,a)->{
    if(m.getName().startsWith("set")){args.put((Integer)a[0],a[1]);return null;}
    if(m.getName().equals("executeQuery")){
     if(sql.contains("for update")){mutex.lock();locked.set(true);return result("global");}
     if(sql.contains("unix_timestamp"))return result(now);
     if(sql.contains("min(max_concurrent)"))return result(rows.values().stream().filter(r->r.containsKey("cap")&&(long)r.get("lease")>now).mapToInt(r->(int)r.get("cap")).min().orElse(2));
     if(sql.contains("count(*)"))return result((int)rows.entrySet().stream().filter(e->e.getKey().startsWith("r:")&&(long)e.getValue().get("lease")>now).count());
     throw new AssertionError(sql);
    }
    if(m.getName().equals("executeUpdate")){
     if(sql.startsWith("insert")){
      if(sql.contains("max_concurrent")){
       rows.put((String)args.get(1),new HashMap<>(Map.of("owner",args.get(2),"cap",args.get(3),"lease",args.get(4))));
      }else rows.put((String)args.get(1),new HashMap<>(Map.of("owner",args.get(2),"lease",args.get(3))));
      return 1;
     }
     if(sql.startsWith("delete")){rows.entrySet().removeIf(e->!e.getKey().equals("global")&&(long)e.getValue().get("lease")<=now);return 1;}
     if(sql.startsWith("update sp_execution_record"))return 0;
     throw new AssertionError(sql);
    }
    return primitive(m.getReturnType());
   });
  }
  ResultSet result(Object value){
   AtomicBoolean read=new AtomicBoolean();
   return proxy(ResultSet.class,(p,m,a)->switch(m.getName()){
    case "next"->!read.getAndSet(true);
    case "getInt"->((Number)value).intValue();
    case "getLong"->((Number)value).longValue();
    case "getString"->String.valueOf(value);
    case "wasNull"->value==null;
    default->primitive(m.getReturnType());
   });
  }
  JdbcTemplate jdbc(){return new JdbcTemplate(source()){
   @Override public void execute(String sql){}
   @Override public int update(String sql){return 1;}
   @Override @SuppressWarnings("unchecked") public <T>T queryForObject(String sql,Class<T> type){return (T)Long.valueOf(now);}
   @Override @SuppressWarnings("unchecked") public <T>T queryForObject(String sql,Class<T> type,Object...args){
    if(sql.contains("min("))return (T)Integer.valueOf(2);
    return (T)Long.valueOf(rows.keySet().stream().filter(k->k.startsWith("r:")).count());
   }
   @Override public int update(String sql,Object...args){
    if(sql.startsWith("insert")&&sql.contains("max_concurrent")){
     rows.put((String)args[0],new HashMap<>(Map.of("owner",args[1],"cap",args[2],"lease",args[3])));return 1;
    }
    if(sql.startsWith("insert"))return 1;
    String id=sql.contains("execution_id=")?(String)args[1]:sql.startsWith("delete")?String.valueOf(args[0]):args.length>1?String.valueOf(args[1]):"none";
    var row=rows.get(id);
    if(sql.startsWith("delete")&&sql.contains("id<>'global'")){
     rows.entrySet().removeIf(e->!e.getKey().equals("global")&&(long)e.getValue().get("lease")<=now);return 1;
    }
    if(sql.startsWith("delete")){return rows.remove(id)!=null?1:0;}
    if(sql.startsWith("update")&&row!=null){
     if((long)row.get("lease")<=now)return 0;
     if(sql.contains("execution_id"))row.put("execution",args[0]);else row.put("lease",args[0]);return 1;
    }
    return 0;
   }
  };}
 }
 static ObjectProvider<Crawler> engine(AtomicInteger cancelled){
  return proxy(ObjectProvider.class,(p,m,a)->new Crawler(){public boolean cancelExecution(String id){cancelled.incrementAndGet();return true;}});
 }
 @Test void twoInstancesCannotAllocateMoreThanSharedCapAndExpiredSlotsAreReusable()throws Exception{
  Database db=new Database();var a=new ClusterAdmissionService(db.jdbc(),engine(new AtomicInteger()),2);var b=new ClusterAdmissionService(db.jdbc(),engine(new AtomicInteger()),2);
  a.run(null);b.run(null);
  ExecutorService callers=Executors.newFixedThreadPool(12);
  try{
   List<Future<String>> jobs=new ArrayList<>();
   for(int i=0;i<20;i++){ClusterAdmissionService service=i%2==0?a:b;jobs.add(callers.submit(service::tryAcquire));}
   List<String> slots=new ArrayList<>();for(var job:jobs){String s=job.get(3,TimeUnit.SECONDS);if(s!=null)slots.add(s);}
   assertEquals(2,slots.size());assertNotEquals(slots.get(0),slots.get(1));
   db.now+=ClusterAdmissionService.LEASE_MS+1;
   assertNotNull(a.tryAcquire());
   assertNull(db.rows.get(slots.get(0)));
   assertNull(db.rows.get(slots.get(1)));
  }finally{callers.shutdownNow();}
 }
 @Test void lowestLiveNodeConfigurationIsSharedAcrossInstances(){
  Database db=new Database();
  var first=new ClusterAdmissionService(db.jdbc(),engine(new AtomicInteger()),1);
  var second=new ClusterAdmissionService(db.jdbc(),engine(new AtomicInteger()),3);
  first.run(null);second.run(null);
  assertNotNull(first.tryAcquire());assertNull(second.tryAcquire());
 }
 @Test void heartbeatDoesNotResurrectExpiredLeaseAndCancelsItsExecution(){
  Database db=new Database();AtomicInteger cancelled=new AtomicInteger();
  ClusterAdmissionService service=new ClusterAdmissionService(db.jdbc(),engine(cancelled),2);service.run(null);
  var lease=service.acquire(()->false);lease.attach("execution");
  db.now+=ClusterAdmissionService.LEASE_MS+1;
  service.heartbeat();
  assertFalse(lease.valid());assertEquals(1,cancelled.get());
  assertEquals(0,db.rows.keySet().stream().filter(k->k.startsWith("r:")).count());
  assertThrows(IllegalStateException.class,()->lease.attach("other"));
 }
}
