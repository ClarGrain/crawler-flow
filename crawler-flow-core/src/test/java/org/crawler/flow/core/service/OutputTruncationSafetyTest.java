package org.crawler.flow.core.service;

import static org.junit.jupiter.api.Assertions.*;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.crawler.flow.context.CrawlerContext;
import org.crawler.flow.core.Crawler;
import org.crawler.flow.core.model.ExecutionOutput;
import org.crawler.flow.core.repository.ExecutionOutputRepository;
import org.crawler.flow.model.CrawlerOutput;
import org.junit.jupiter.api.Test;

class OutputTruncationSafetyTest {
    static void set(Object target,String name,Object value) throws Exception {
        Field field=target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target,value);
    }
    static CrawlerOutput output(String value) {
        CrawlerOutput row=new CrawlerOutput();
        row.setOutputNames(List.of("name"));
        row.setValues(List.of(value));
        return row;
    }
    @SuppressWarnings("unchecked")
    ExecutionOutputService service(List<ExecutionOutput> saved,int maximum) throws Exception {
        ExecutionOutputRepository repository=(ExecutionOutputRepository)Proxy.newProxyInstance(
                getClass().getClassLoader(),new Class[]{ExecutionOutputRepository.class},(proxy,method,args)->{
                    switch(method.getName()) {
                        case "deleteByExecutionId": saved.clear();return 0;
                        case "saveAll": saved.addAll((List<ExecutionOutput>)args[0]);return args[0];
                        case "countByExecutionId": return (long)saved.size();
                        case "flush": return null;
                        default: throw new UnsupportedOperationException(method.getName());
                    }
                });
        ExecutionOutputService service=new ExecutionOutputService(repository);
        set(service,"persistMaxRows",maximum);
        return service;
    }
    @Test void partialWriteIsNotReportedAsAllOutputsPersisted() throws Exception {
        List<ExecutionOutput> saved=new ArrayList<>();
        ExecutionOutputService service=service(saved,1);
        assertFalse(service.saveOutputs("run","flow",List.of(output("first"),output("second"))));
        assertEquals(1,saved.size());
        assertEquals(0,saved.get(0).getRowIndex());
        assertTrue(saved.get(0).getDataJson().contains("first"));
    }
    @Test void truncatedRunKeepsAllPendingDedupMarksAndReportsCounts() throws Exception {
        List<ExecutionOutput> saved=new ArrayList<>();
        Crawler engine=new Crawler();
        set(engine,"executionOutputService",service(saved,1));
        AtomicReference<String> state=new AtomicReference<>(),error=new AtomicReference<>(),category=new AtomicReference<>();
        ExecutionRecordService records=new ExecutionRecordService(null) {
            @Override public void finish(String id,String status,int count,String message,List<CrawlerOutput> rows,String failure,String snapshot,String timings) {
                state.set(status);error.set(message);category.set(failure);assertEquals(2,count);
            }
        };
        set(engine,"executionRecordService",records);
        CrawlerContext context=new CrawlerContext();
        context.addOutput(output("first"));context.addOutput(output("second"));
        context.addPendingDedupMark("books","first","first");
        context.addPendingDedupMark("books","second","second");
        Method finish=Crawler.class.getDeclaredMethod("finishRecord",String.class,CrawlerContext.class,Exception.class,String.class,String.class,String.class);
        finish.setAccessible(true);finish.invoke(engine,"run",context,null,"flow","Flow",null);
        assertEquals("PARTIALLY_SUCCEEDED",state.get());
        assertEquals("OUTPUT_STORAGE",category.get());
        assertTrue(error.get().contains("输出 2 行"),error.get());
        assertTrue(error.get().contains("已保存 1 行"),error.get());
        assertEquals(2,context.getPendingDedupMarks().size());
        assertEquals(1,saved.size());
    }
    @Test void completedSnapshotIncludesRoundedNextSecondWithoutChangingIncrementalWindow() throws Exception {
        long start=IncrementalExportTest.T0+400;
        List<ExecutionOutput> rows=new ArrayList<>();
        rows.add(IncrementalExportTest.row("rounded","done",0,IncrementalExportTest.T0+1000));
        ExecutionOutputService service=new ExecutionOutputService(IncrementalExportTest.fakeRepository(rows));
        org.crawler.flow.core.model.ExecutionRecord record=new org.crawler.flow.core.model.ExecutionRecord();
        record.setId("done");record.setEndTime(new java.util.Date(start));
        org.crawler.flow.core.repository.ExecutionRecordRepository records=(org.crawler.flow.core.repository.ExecutionRecordRepository)Proxy.newProxyInstance(
                getClass().getClassLoader(),new Class[]{org.crawler.flow.core.repository.ExecutionRecordRepository.class},(p,m,a)->java.util.Optional.of(record));
        set(service,"executionRecords",records);
        assertEquals(1L,service.query("done",null,1,20,null,null,start).get("total"));
        assertEquals(IncrementalExportTest.T0+2000,service.query("done",null,1,20,null,null,start).get("snapshotUntil"));
        assertEquals(0L,service.query("done",null,1,20,null,IncrementalExportTest.T0-1000,start).get("total"));
        assertEquals(IncrementalExportTest.T0,service.query("done",null,1,20,null,IncrementalExportTest.T0-1000,start).get("snapshotUntil"));
    }

    @Test void atLimitAndEmptyOutputsRemainSuccessful() throws Exception {
        List<ExecutionOutput> saved=new ArrayList<>();ExecutionOutputService service=service(saved,1);
        assertTrue(service.saveOutputs("run","flow",List.of(output("first"))));
        assertEquals(1,saved.size());
        assertTrue(service.saveOutputs("empty","flow",List.of()));
    }
}
