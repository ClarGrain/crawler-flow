package org.crawler.flow.controller;

import java.lang.reflect.*;
import java.util.*;
import jakarta.servlet.http.HttpServletRequest;
import org.crawler.flow.core.model.ExecutionCheckpoint;
import org.crawler.flow.core.model.ExecutionRecord;
import org.crawler.flow.core.service.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class BatchResumePreflightTest {
    static void set(ExecutionRecordController controller,String field,Object value)throws Exception{
        var f=ExecutionRecordController.class.getDeclaredField(field);f.setAccessible(true);f.set(controller,value);
    }
    @Test @SuppressWarnings("unchecked") void preflightChecksEveryRecordAndNeverExecutesOrLeases()throws Exception{
        var records=new ExecutionRecordService(null){
            @Override public ExecutionRecord get(String id){
                if(id.equals("missing"))return null;
                var r=new ExecutionRecord();r.setId(id);r.setFlowId(id.equals("foreign")?"other":"owned");r.setFlowName("流程");return r;
            }
        };
        var flows=new CrawlerFlowService(){
            @Override public void assertTenant(String id,String tenant){
                assertEquals("default",tenant);
                if(!id.equals("owned"))throw new IllegalArgumentException("foreign secret");
            }
        };
        var checkpoints=new CheckpointService(null){
            @Override public ExecutionCheckpoint getByExecution(String id){
                if(id.startsWith("no"))return null;
                assertNotEquals("foreign",id);
                var c=new ExecutionCheckpoint();c.setStatus(id.equals("consumed")?"CONSUMED":ExecutionCheckpoint.STATUS_READY);
                if(id.equals("leased"))c.setLeaseUntil(new Date(System.currentTimeMillis()+60_000));
                return c;
            }
            @Override public Long acquireLease(String id,String owner){throw new AssertionError("preflight must not acquire leases");}
        };
        var controller=new ExecutionRecordController(records);
        set(controller,"authEnabled",false);set(controller,"flowService",flows);set(controller,"checkpointService",checkpoints);
        set(controller,"request",Proxy.newProxyInstance(HttpServletRequest.class.getClassLoader(),new Class<?>[]{HttpServletRequest.class},
                (proxy,method,args)->method.getName().equals("getMethod")?"POST":null));
        var result=(List<Map<String,Object>>)controller.resumeSelectedPreflight(Map.of("ids",
                List.of("ok","missing","foreign","leased","consumed","no1","no2","no3","ok"))).getData();
        assertEquals(8,result.size());
        assertEquals(1,result.stream().filter(r->Boolean.TRUE.equals(r.get("eligible"))).count());
        assertFalse(result.toString().contains("foreign secret"));
        assertFalse(result.get(2).containsKey("flowName"));
        assertTrue(result.get(3).get("message").toString().contains("正在被续跑"));
        assertTrue(result.get(7).get("message").toString().contains("没有可续跑"));
    }
}
