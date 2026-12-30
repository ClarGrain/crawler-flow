package com.crawler.flow.core.service;

import java.lang.reflect.Proxy;
import java.util.*;
import com.crawler.flow.core.model.ExportTask;
import com.crawler.flow.core.repository.ExportTaskRepository;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import static org.junit.jupiter.api.Assertions.*;

class DataExportRegressionTest {
    static class ExportJdbc extends JdbcTemplate {
        final List<String> queries=new ArrayList<>();
        List<String> columns=List.of("amount");
        @Override @SuppressWarnings("unchecked") public <T>T queryForObject(String sql,Class<T> type,Object...args){return (T)Long.valueOf(1);}
        @Override @SuppressWarnings("unchecked") public <T>List<T> queryForList(String sql,Class<T> type,Object...args){return (List<T>)List.of("default");}
        @Override public List<Map<String,Object>> queryForList(String sql,Object...args){
            queries.add(sql);
            if(sql.contains("sp_export_task_scope"))return List.of(Map.of("query_text","absent","columns_json",com.alibaba.fastjson2.JSON.toJSONString(columns)));
            if(sql.contains("json_table"))return List.of(Map.of("field_name","id"),Map.of("field_name","amount"));
            return List.of();
        }
    }
    @Test void completeRowsUsesTheSameStableDefaultOrderAsTheList(){
        var jdbc=new ExportJdbc();var service=new DataCenterService(jdbc);
        service.rows("default","flow",null,"",null,false,1,50);
        service.completeRows("default","flow",null,"");
        var reads=jdbc.queries.stream().filter(sql->sql.contains("order by")&&!sql.contains("json_table")).toList();
        assertEquals(2,reads.size());
        for(String sql:reads)assertTrue(sql.contains("order by o.create_date desc,o.row_index asc,o.id asc"),sql);
    }
    @Test void explicitSortAndStableTiesMatchAcrossPages(){
        for(boolean desc:List.of(false,true)){
            var jdbc=new ExportJdbc(){
                @Override public List<Map<String,Object>> queryForList(String sql,Object...args){
                    if(!sql.contains("order by"))return super.queryForList(sql,args);
                    queries.add(sql);
                    int size=((Number)args[args.length-2]).intValue(),offset=((Number)args[args.length-1]).intValue();
                    var result=new ArrayList<Map<String,Object>>();
                    for(int i=offset;i<Math.min(offset+size,2001);i++)result.add(Map.of("data_json","{\"id\":"+i+",\"amount\":1}"));
                    return result;
                }
            };
            var service=new DataCenterService(jdbc);
            var listed=new ArrayList<Object>();
            for(int page=1;page<=3;page++)listed.addAll((List<?>)service.rows("default","flow","execution","","amount",desc,page,1000).get("rows"));
            var exported=service.completeRows("default","flow","execution","","amount",desc);
            assertEquals(listed,exported);assertEquals(2001,exported.size());
            var orders=jdbc.queries.stream().filter(sql->sql.contains("order by")).map(sql->sql.substring(sql.indexOf("order by"))).distinct().toList();
            assertEquals(1,orders.size());assertTrue(orders.get(0).contains("decimal(40,10)) end "+(desc?"desc":"asc")));
            assertTrue(orders.get(0).contains(",o.id asc"));
        }
    }
    @Test void executionDefaultOrderUsesRowIndexBeforeStorageTime(){
        var jdbc=new ExportJdbc();var service=new DataCenterService(jdbc);
        service.rows("default","flow","execution","",null,false,1,50);
        service.completeRows("default","flow","execution","");
        for(String sql:jdbc.queries.stream().filter(q->q.contains("order by")).toList())
            assertTrue(sql.contains("order by o.row_index asc,o.create_date desc,o.id asc"),sql);
    }
    @Test void schemaValidationIgnoresSearchWhilePreservingVisibilityAndTenantGuard(){
        var jdbc=new ExportJdbc();var service=new DataCenterService(jdbc);
        assertEquals(List.of("amount"),service.exportColumns("default","flow","execution",List.of("amount")));
        String schema=jdbc.queries.get(0);
        assertFalse(schema.contains("locate("));assertTrue(schema.contains("sp_trial_result"));assertTrue(schema.contains("o.execution_id=?"));
        assertThrows(IllegalArgumentException.class,()->service.exportColumns("default","flow","execution",List.of("removed")));
    }
    @Test void zeroMatchingRowsWithValidColumnsCompletesForEveryFormat(){
        for(String format:List.of("csv","json","jsonl","xlsx")){
            var jdbc=new ExportJdbc();var task=run(jdbc,format);
            assertEquals(ExportTask.DONE,task.getStatus(),format+" "+task.getErrorMessage());
            assertEquals(0,task.getRowCount());
            if(format.equals("csv"))assertEquals("\uFEFFamount\r\n",task.getContent());
            if(format.equals("json"))assertEquals("[]",task.getContent());
            if(format.equals("jsonl"))assertEquals("",task.getContent());
        }
    }
    @Test void exportSelectionRoundTripsOldAndSortedScope() {
        for (var selection:List.of(
                new ExportTaskService.ExportSelection(null,null,false),
                new ExportTaskService.ExportSelection(List.of("amount","title"),null,false),
                new ExportTaskService.ExportSelection(List.of("title"),"amount",true),
                new ExportTaskService.ExportSelection(null,"amount",false)))
            assertEquals(selection,ExportTaskService.ExportSelection.read(selection.serialize()));
    }
    @Test void sortedAsyncScopeRetainsOrderWhenReadBackByWorker(){
        var jdbc=new ExportJdbc(){
            @Override public List<Map<String,Object>> queryForList(String sql,Object...args){
                if(sql.contains("sp_export_task_scope"))return List.of(Map.of("columns_json",
                    "{\"columns\":[\"amount\"],\"sort\":\"amount\",\"desc\":true}"));
                return super.queryForList(sql,args);
            }
        };
        var task=run(jdbc,"json");
        assertEquals(ExportTask.DONE,task.getStatus());
        assertTrue(jdbc.queries.stream().anyMatch(sql->sql.contains("decimal(40,10)) end desc")));
    }
    @Test void matchingRowsExportOnlyTheSelectedColumn(){
        var jdbc=new ExportJdbc(){
            @Override public List<Map<String,Object>> queryForList(String sql,Object...args){
                if(sql.startsWith("select o.data_json"))return List.of(Map.of("data_json","{\"id\":1,\"amount\":42}"));
                return super.queryForList(sql,args);
            }
        };
        var task=run(jdbc,"json");
        assertEquals(ExportTask.DONE,task.getStatus());assertEquals(1,task.getRowCount());assertEquals("[{\"amount\":42}]",task.getContent());
    }
    @Test void absentColumnIsClearlyRejectedEvenWhenFilterHasNoMatches(){
        var jdbc=new ExportJdbc();jdbc.columns=List.of("removed");
        var task=run(jdbc,"csv");
        assertEquals(ExportTask.FAILED,task.getStatus());
        assertTrue(task.getErrorMessage().contains("字段"));
    }
    private static void setField(Object target,String name,Object value){
        try{var field=target.getClass().getDeclaredField(name);field.setAccessible(true);field.set(target,value);}
        catch(ReflectiveOperationException e){throw new AssertionError(e);}
    }
    private ExportTask run(ExportJdbc jdbc,String format){
        var task=new ExportTask();task.setId("task");task.setFlowId("flow");task.setFormat(format);
        var repository=(ExportTaskRepository)Proxy.newProxyInstance(getClass().getClassLoader(),new Class[]{ExportTaskRepository.class},(proxy,method,args)->switch(method.getName()){
            case "findById"->Optional.of(task);case "save"->args[0];default->throw new UnsupportedOperationException(method.getName());
        });
        var service=new ExportTaskService(repository,null);
        setField(service,"jdbc",jdbc);
        setField(service,"datasets",new DataCenterService(jdbc));
        setField(service,"signSecret","local-test");
        try{service.runTask("task");return task;}finally{service.close();}
    }
}
