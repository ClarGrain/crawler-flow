package org.crawler.flow.core.service;

import java.util.*;
import org.crawler.flow.core.Crawler;
import org.crawler.flow.core.model.ExecutionOutput;
import org.crawler.flow.core.model.ExecutionRecord;
import org.crawler.flow.core.model.CrawlerFlow;
import org.springframework.jdbc.core.JdbcTemplate;
import static org.crawler.flow.core.service.OutputTruncationSafetyTest.*;
import java.util.concurrent.*;
import org.crawler.flow.context.CrawlerContext;
import org.crawler.flow.model.CrawlerOutput;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class TrialIsolationTest {
    @Test void explicitLimitMustBeAnIntegerWithinTheSelectedMode() {
        assertEquals(10, ParameterizedRunService.effectiveLimit(null, true));
        assertEquals(0, ParameterizedRunService.effectiveLimit(0, false));
        assertEquals(20, ParameterizedRunService.effectiveLimit(20, false));
        assertEquals(3, ParameterizedRunService.effectiveLimit(3, true));
        for (int bad : new int[]{0, -1, 11, Integer.MAX_VALUE})
            assertThrows(IllegalArgumentException.class, () -> ParameterizedRunService.effectiveLimit(bad,true));
        assertThrows(IllegalArgumentException.class, () -> ParameterizedRunService.effectiveLimit(-1,false));
        for (Object bad : Arrays.asList(null, -2, "oops", 2.9, "3.1", true, " ", 4294967296L, List.of()))
            assertThrows(IllegalArgumentException.class, () -> ParameterizedRunService.parseLimit(bad));
        assertEquals(8, ParameterizedRunService.parseLimit("8"));
    }

    @Test void legacyRequestsCannotDisableTheTrialCeilingOnRecovery(){
        for(Object old:Arrays.asList(null,0,-1,12,"not a limit","2147483648",2.5))
            assertEquals(10,ParameterizedRunService.restoredTrialLimit(old));
        assertEquals(4,ParameterizedRunService.restoredTrialLimit("4"));
    }

    @Test void concurrentOutputsCannotPassTheLimit() throws Exception {
        var pool=Executors.newFixedThreadPool(12);
        try {
            for (int i=0;i<20;i++) {
                var context=new CrawlerContext();
                context.setRunLimit(1);
                var barrier=new CyclicBarrier(12);
                var work=new ArrayList<Callable<Boolean>>();
                for (int j=0;j<12;j++) work.add(()->{
                    barrier.await(10,TimeUnit.SECONDS);
                    context.addOutput(new CrawlerOutput());
                    return true;
                });
                for(var f:pool.invokeAll(work))assertTrue(f.get());
                assertEquals(1,context.getOutputs().size());
            }
        } finally {pool.shutdownNow();}
    }

    @Test void stagedPayloadPreservesTypesMetadataAndValuesBeyondPreviewLength(){
        CrawlerOutput row=new CrawlerOutput();
        row.setNodeId("7");row.setNodeName("输出");
        row.addOutput("amount",8);row.addOutput("active",false);
        row.addOutput("title","x".repeat(1100));
        row.addOutput("tags", List.of("标签","test"));
        String encoded=TrialResultService.encode(List.of(row));
        var saved=TrialResultService.decode(encoded).get(0);
        assertEquals("7",saved.getNodeId());
        assertEquals("输出",saved.getNodeName());
        assertEquals(ExecutionOutputService.rowData(row),ExecutionOutputService.rowData(saved));
    }

    @Test void temporaryExecutionNeverPersistsActivePrefixesOrFinalRows() throws Exception {
        List<ExecutionOutput> saved=new ArrayList<>();
        var engine=new Crawler();
        set(engine,"executionOutputService",new OutputTruncationSafetyTest().service(saved,10));
        set(engine,"executionRecordService",new ExecutionRecordService(null){
            @Override public ExecutionRecord get(String id){
                var record=new ExecutionRecord();
                record.setId(id);record.setFlowId("flow");return record;
            }
            @Override public void progress(String id,int count,String timings) {}
            @Override public void finish(String id,String status,int count,String message,List<CrawlerOutput> rows,
                                         String failure,String snapshot,String timings){
                assertEquals(1,count);
            }
        });
        CrawlerContext context=new CrawlerContext();
        context.setTrial(true);
        context.addOutput(output("temporary"));
        context.addPendingDedupMark("test","first","first");
        var contexts=Crawler.class.getDeclaredField("runningContexts");
        contexts.setAccessible(true);
        @SuppressWarnings("unchecked")
        var active=(Map<String,CrawlerContext>)contexts.get(engine);
        active.put("sample",context);
        engine.persistRunningProgress();
        assertTrue(saved.isEmpty());
        active.clear();
        var finish=Crawler.class.getDeclaredMethod("finishRecord",String.class,CrawlerContext.class,
                Exception.class,String.class,String.class,String.class);
        finish.setAccessible(true);
        finish.invoke(engine,"sample",context,null,"flow","Flow",null);
        assertTrue(saved.isEmpty());
        assertEquals(1,context.getPendingDedupMarks().size());
    }

    @Test void promotionUsesOnlyTheSelectedUnpromotedRowsAndAppliesTheQualityGate() throws Exception {
        var stored=new LinkedHashMap<String,Map<String,Object>>();
        Set<String> existing=new HashSet<>();
        var db=new JdbcTemplate(){
            @Override public <T> T queryForObject(String sql, Class<T> type, Object...args) {
                assertEquals("select count(*) from sp_execution_output where execution_id=?",sql);
                return type.cast(existing.contains(args[0])?1L:0L);
            }
            @Override public int update(String sql,Object... args) {
                if(sql.contains("insert into sp_trial_result")){
                    stored.put((String)args[0],Map.of("flow_id",args[1],"outputs_json",args[4],"output_count",args[5]));
                    return 1;
                }
                assertTrue(sql.contains("status='TEMP'"));
                return stored.remove(args[0])==null?0:1;
            }
            @Override public List<Map<String,Object>> queryForList(String sql,Object... args) {
                assertTrue(sql.contains("t.status='TEMP'") && sql.contains("tenant_id"));
                if(!"tenant".equals(args[1]) || !stored.containsKey(args[0]))return List.of();
                return List.of(stored.get(args[0]));
            }
        };
        var saved=new ArrayList<ExecutionOutput>();
        var service=new TrialResultService(db,new OutputTruncationSafetyTest().service(saved,10),
            new DataQualityAcceptanceService(null,null){
                @Override public void beforePersist(String flow,List<CrawlerOutput> rows){
                    assertEquals("second",rows.get(0).getValues().get(0));
                }
            });
        var flow=new CrawlerFlow("flow","Flow");
        for(String id:List.of("first","second")) service.stage(id,flow,Map.of(),List.of(output(id)));
        assertTrue(saved.isEmpty());
        assertEquals("first",service.preview("first","tenant").get(0).get("name"));
        assertThrows(IllegalArgumentException.class,()->service.promote("second","another"));
        existing.add("first");
        assertThrows(IllegalArgumentException.class,()->service.promote("first","tenant"));
        assertTrue(saved.isEmpty());
        assertEquals("FORMAL",service.promote("second","tenant").get("status"));
        assertEquals(1,saved.size());
        assertEquals("second",saved.get(0).getExecutionId());
        assertTrue(stored.containsKey("first"));
        assertThrows(IllegalArgumentException.class,()->service.promote("second","tenant"));
        assertEquals(1,saved.size());
    }
}
