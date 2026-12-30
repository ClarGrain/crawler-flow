package com.crawler.flow.controller;

import java.lang.reflect.Field;
import java.math.BigInteger;
import java.util.*;
import com.crawler.flow.core.Crawler;
import com.crawler.flow.core.model.CrawlerFlow;
import com.crawler.flow.core.service.*;
import com.crawler.flow.model.CrawlerOutput;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RunParameterSchemaTest {
    static final List<Map<String,Object>> SCHEMA=List.of(
        Map.of("name","keyword","required",true,"type","string"),
        Map.of("name","flag","type","boolean","default",true),
        Map.of("name","count","type","integer","default",5));
    static CrawlerFlow flow() {
        CrawlerFlow flow=new CrawlerFlow("flow","参数流程");
        flow.setXml("<root><JsonProperty>"+com.alibaba.fastjson2.JSON.toJSONString(Map.of("param-schema",SCHEMA))+"</JsonProperty></root>");
        return flow;
    }
    static void inject(Object target,String name,Object value) throws Exception {
        Field field=target.getClass().getDeclaredField(name); field.setAccessible(true); field.set(target,value);
    }
    static class Flows extends CrawlerFlowService {
        final CrawlerFlow flow=flow();
        boolean denied;
        public CrawlerFlow get(String id) { return flow; }
        public void assertTenant(String id,String tenant) {
            if(denied) throw new SecurityException("tenant denied");
        }
    }
    static class Queue extends ExecutionQueueService implements AutoCloseable {
        int runs; Map<String,Object> variables;
        Queue(){super(null,null,null,1,1,false,"","skip");}
        public List<CrawlerOutput> runSync(CrawlerFlow flow,Map<String,Object> variables,String trigger){
            runs++; this.variables=variables; return List.of();
        }
    }
    @Test void restAppliesSchemaBeforeQueueAndPreservesTenantBoundary() throws Exception {
        CrawlerRestController controller=new CrawlerRestController(); Flows flows=new Flows();
        try(Queue queue=new Queue()) {
            inject(controller,"crawlerFlowService",flows); inject(controller,"queue",queue);
            var missing=controller.run("flow",Map.of("count",2),null);
            assertEquals(0,missing.getCode()); assertTrue(missing.getMessage().contains("keyword"));
            assertEquals(0,queue.runs);
            assertEquals(1,controller.run("flow",Map.of("keyword","手机","count","0"),null).getCode());
            assertEquals(Map.of("keyword","手机","count",0L,"flag",true),queue.variables);
            assertEquals(0,controller.run("flow",Map.of("keyword","手机","flag","banana"),null).getCode());
            assertEquals(1,queue.runs);
            flows.denied=true;
            assertThrows(SecurityException.class,()->controller.run("flow",Map.of("keyword","手机"),null));
            flows.denied=false; flows.flow.setXml("<root/>");
            Map<String,Object> legacy=Map.of("flag","banana","count",2.9);
            assertEquals(1,controller.run("flow",legacy,null).getCode()); assertEquals(legacy,queue.variables);
            assertEquals(1,controller.run("flow",null,null).getCode()); assertNull(queue.variables);
        }
    }
    @Test void strictTypesRejectInvalidValuesAndKeepZeroAndFalse() {
        for(Object invalid:List.of("banana","1",1)) {
            var e=assertThrows(IllegalArgumentException.class,()->FlowTransferService.applyParamSchema(SCHEMA,Map.of("keyword","k","flag",invalid)));
            assertTrue(e.getMessage().contains("flag"));
        }
        for(Object invalid:List.of(2.9,"2.9",Double.NaN,Double.POSITIVE_INFINITY,new BigInteger("9223372036854775808"),"9223372036854775808","-9223372036854775809","bad")) {
            var e=assertThrows(IllegalArgumentException.class,()->FlowTransferService.applyParamSchema(SCHEMA,Map.of("keyword","k","count",invalid)));
            assertTrue(e.getMessage().contains("count"));
        }
        for(Object zero:List.of(0,"0",0.0)) {
            var result=FlowTransferService.applyParamSchema(SCHEMA,Map.of("keyword","k","count",zero,"flag",false));
            assertEquals(0L,result.get("count")); assertEquals(false,result.get("flag"));
        }
    }
    @Test void exactIntegerBoundariesAndBooleanTextRemainSupported() {
        assertEquals(Long.MIN_VALUE,FlowTransferService.applyParamSchema(SCHEMA,Map.of("keyword","k","count",Long.MIN_VALUE)).get("count"));
        assertEquals(Long.MAX_VALUE,FlowTransferService.applyParamSchema(SCHEMA,Map.of("keyword","k","count",String.valueOf(Long.MAX_VALUE))).get("count"));
        assertEquals(true,FlowTransferService.applyParamSchema(SCHEMA,Map.of("keyword","k","flag"," TRUE ")).get("flag"));
        assertEquals(false,FlowTransferService.applyParamSchema(SCHEMA,Map.of("keyword","k","flag","false")).get("flag"));
    }
    @Test void parameterizedInvalidInputsNeverReachHistoryOrEngine() {
        int[] calls={0,0};
        var jdbc=new org.springframework.jdbc.core.JdbcTemplate(){
            public int update(String sql,Object... args){calls[0]++; return 1;}
        };
        var engine=new Crawler(){
            public List<CrawlerOutput> run(CrawlerFlow flow,Map<String,Object> params,String trigger){calls[1]++; return List.of();}
        };
        var service=new ParameterizedRunService(engine,new Flows(),jdbc);
        for(Map<String,Object> params:List.of(Map.<String,Object>of("keyword","k","count",2.9),Map.<String,Object>of("keyword","k","flag","banana"),Map.<String,Object>of("count",2))) {
            assertThrows(IllegalArgumentException.class,()->service.run("flow",params,0,false,false));
            assertArrayEquals(new int[]{0,0},calls);
        }
        var result=service.run("flow",Map.of("keyword","k","count",0,"flag",false),0,false,false);
        assertEquals(Map.of("keyword","k","count",0L,"flag",false),result.get("params"));
        assertArrayEquals(new int[]{1,1},calls);
        var defaulted=service.run("flow",Map.of("keyword","手机","count","0"),0,false,false);
        assertEquals(Map.of("keyword","手机","count",0L,"flag",true),defaulted.get("params"));
    }
}
