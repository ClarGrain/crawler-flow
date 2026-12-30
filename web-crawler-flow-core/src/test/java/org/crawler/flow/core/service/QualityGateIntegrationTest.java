package org.crawler.flow.core.service;

import java.lang.reflect.Method;
import java.util.*;
import org.crawler.flow.context.CrawlerContext;
import org.crawler.flow.core.Crawler;
import org.crawler.flow.core.model.ExecutionOutput;
import org.crawler.flow.model.CrawlerOutput;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import static org.junit.jupiter.api.Assertions.*;
import static org.crawler.flow.core.service.OutputTruncationSafetyTest.*;

class QualityGateIntegrationTest {
    @Test void partialFailureCannotPublishRejectedRows() throws Exception {
        Crawler engine=new Crawler();
        var saved=new ArrayList<ExecutionOutput>();
        var store=new OutputTruncationSafetyTest().service(saved,10);
        set(engine,"executionOutputService",store);
        set(engine,"acceptance",new DataQualityAcceptanceService(null,null){
            @Override public void beforePersist(String flow,List<CrawlerOutput> rows){
                assertEquals(1,rows.size());
                throw new QualityRejectedException("验收未通过");
            }
        });
        var outcome=new ArrayList<String>();
        set(engine,"executionRecordService",new ExecutionRecordService(null){
            @Override public void finish(String id,String state,int size,String message,List<CrawlerOutput> rows,
                                         String category,String snapshot,String timings){
                outcome.add(state);outcome.add(category);
                assertTrue(message.contains("下游失败")&&message.contains("验收未通过"));
            }
        });
        var context=new CrawlerContext();
        context.addOutput(output("sample"));
        context.addPendingDedupMark("test","one","one");
        context.addError("下游失败");
        Method finish=Crawler.class.getDeclaredMethod("finishRecord",String.class,CrawlerContext.class,Exception.class,
                String.class,String.class,String.class);
        finish.setAccessible(true);
        assertEquals(false,finish.invoke(engine,"run",context,null,"flow","demo",null));
        assertEquals(List.of("FAILED","DATA_QUALITY"),outcome);
        assertTrue(saved.isEmpty());
        assertTrue(context.getOutputs().isEmpty());
        assertEquals(1,context.getPendingDedupMarks().size());
    }

    @Test void processLimitCannotExceedGlobalLimit() throws Exception {
        List<ExecutionOutput> saved=new ArrayList<>();
        var store=new OutputTruncationSafetyTest().service(saved,2);
        set(store,"db",new JdbcTemplate(){
            @Override public <T>List<T> queryForList(String sql,Class<T> type,Object...args){
                return List.of(type.cast("small".equals(args[0])?1:400));
            }
        });
        assertFalse(store.saveOutputs("run","small",List.of(output("a"),output("b"))));
        assertEquals(1,saved.size());
        assertEquals(2,store.persistenceLimit("large"));
    }
}
