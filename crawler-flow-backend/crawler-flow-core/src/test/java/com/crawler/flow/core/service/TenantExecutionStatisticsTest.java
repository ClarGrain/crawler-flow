package com.crawler.flow.core.service;

import static org.junit.jupiter.api.Assertions.*;
import java.lang.reflect.Proxy;
import java.time.*;
import java.util.*;
import com.crawler.flow.core.model.ExecutionRecord;
import com.crawler.flow.core.repository.ExecutionRecordRepository;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;

class TenantExecutionStatisticsTest {
    private static ExecutionRecordRepository repository(List<String> calls){
        return (ExecutionRecordRepository)Proxy.newProxyInstance(ExecutionRecordRepository.class.getClassLoader(),new Class[]{ExecutionRecordRepository.class},(proxy,m,args)->{
            String name=m.getName();calls.add(name);
            if(name.equals("toString"))return "tenant-repository";
            assertNotNull(args,name);assertEquals("tenant-a",args[0],name+" must receive tenant");
            return switch(name){
                case "statsByStatusScoped"->List.<Object[]>of(new Object[]{"SUCCESS",2L,100D,20L,2L},new Object[]{"PARTIALLY_SUCCEEDED",1L,200D,3L,1L},new Object[]{"FAILED",1L,null,0L,0L});
                case "statsByFailureCategoryScoped"->List.<Object[]>of(new Object[]{"OTHER",1L});
                case "statsByFlowScoped"->List.<Object[]>of(new Object[]{"flow-a","租户 A",4L,2L,1L,133.3D,new Date(),23L,1L});
                case "lastStartTimeScoped"->new Date();
                case "countWindowScoped"->args[3]==null?4L:switch(String.valueOf(args[3])){case "SUCCESS"->2L;case "FAILED","PARTIALLY_SUCCEEDED"->1L;default->0L;};
                case "windowScoped","recentScoped"->{var r=new ExecutionRecord();r.setId("run-a");r.setFlowId("flow-a");r.setFlowName("租户 A");r.setStatus("SUCCESS");r.setStartTime(new Date());r.setOutputCount(10);yield List.of(r);}
                case "failureTopFlowsScoped"->List.<Object[]>of(new Object[]{"flow-a","租户 A",1L});
                case "filtered"->new PageImpl<>(List.of());
                default->throw new AssertionError("Unscoped repository call: "+name);
            };
        });
    }
    @Test void statsIncludesPartialInDenominatorAndUsesTenantScopedAggregates(){
        var calls=new ArrayList<String>();var service=new ExecutionRecordService(repository(calls));
        var result=service.stats("tenant-a",null,7);
        assertEquals(4L,result.get("total"));assertEquals(0.5,result.get("successRate"));assertEquals(133L,result.get("avgDurationMs"));
        assertEquals(0.5,((Map<?,?>)((List<?>)result.get("byFlow")).get(0)).get("successRate"));
        assertTrue(calls.contains("statsByFailureCategoryScoped"));
    }
    @Test void dashboardAndFailuresNeverFallBackToGlobalQueries(){
        var calls=new ArrayList<String>();var service=new ExecutionRecordService(repository(calls));
        var dashboard=service.dashboardStats("tenant-a");
        assertEquals(4L,dashboard.get("todayTotal"));assertEquals(0.5,dashboard.get("todaySuccessRate"));
        assertEquals(7,((List<?>)dashboard.get("last7Days")).size());
        assertEquals("租户 A",((ExecutionRecord)((List<?>)dashboard.get("recentExecutions")).get(0)).getFlowName());
        service.failures("tenant-a",null,7,1,20);
        assertTrue(calls.contains("filtered"));
    }
    @Test void tenantSqlIncludesArchivedOwnershipAndDefaultUnboundRuns()throws Exception{
        var method=ExecutionRecordRepository.class.getMethod("statsByStatusScoped",String.class,String.class,Date.class);
        String sql=method.getAnnotation(org.springframework.data.jpa.repository.Query.class).value();
        assertTrue(sql.contains("sp_flow_trash"));assertTrue(sql.contains(":tenant"));assertTrue(sql.contains("r.flow_id is null"));
    }
}
