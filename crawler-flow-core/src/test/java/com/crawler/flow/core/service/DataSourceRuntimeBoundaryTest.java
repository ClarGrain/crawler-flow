package com.crawler.flow.core.service;

import static org.junit.jupiter.api.Assertions.*;
import java.lang.reflect.*;
import java.util.*;
import com.crawler.flow.context.CrawlerContext;
import com.crawler.flow.core.model.CrawlerFlow;
import com.crawler.flow.core.repository.CrawlerFlowRepository;
import com.crawler.flow.core.executor.shape.ExecuteSQLExecutor;
import com.crawler.flow.core.executor.shape.ProcessExecutor;
import com.crawler.flow.model.CrawlerNode;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

class DataSourceRuntimeBoundaryTest {
    static final String A="tenant-a",B="tenant-b";
    static String xml(String props){return "<mxGraphModel><root><mxCell id=\"0\"><JsonProperty>"+props+"</JsonProperty></mxCell></root></mxGraphModel>";}
    static class Sources extends DataSourceService {
        List<String> checked=new ArrayList<>();
        @Override public void require(String tenant,String id){checked.add(tenant+":"+id);if(!(A.equals(tenant)&&"source-a".equals(id)||B.equals(tenant)&&"source-b".equals(id)))throw new IllegalArgumentException("foreign source");}
    }
    static class Store extends JdbcTemplate {
        Map<String,String> tenant=new HashMap<>(Map.of("child-a",A,"child-b",B));
        Map<String,String> content=new HashMap<>(Map.of("child-a",xml("{\"shape\":\"executeSql\",\"datasourceId\":\"source-a\"}"),"child-b",xml("{\"shape\":\"executeSql\",\"datasourceId\":\"source-b\"}")));
        @Override @SuppressWarnings("unchecked") public <T>List<T> queryForList(String sql,Class<T> type,Object...args){
            String id=String.valueOf(args[0]);if(sql.startsWith("select coalesce"))return tenant.containsKey(id)?List.of((T)tenant.get(id)):List.of();
            return content.containsKey(id)&&Objects.equals(tenant.get(id),args[1])?List.of((T)content.get(id)):List.of();
        }
    }
    static void field(Object target,String name,Object value)throws Exception{Field field=target.getClass().getDeclaredField(name);field.setAccessible(true);field.set(target,value);}
    @Test void trustedScopeSurvivesContextMutationAndDifferentThreads()throws Exception{
        var context=new CrawlerContext();assertThrows(IllegalStateException.class,()->DataSourceExecutionScope.tenant(context));
        try(var request=DataSourceExecutionScope.request(A)){DataSourceExecutionScope.captureRequest(context);}
        context.put("tenantId",B);context.put("__tenant",B);
        assertEquals(A,DataSourceExecutionScope.tenant(context));
        var task=new java.util.concurrent.FutureTask<String>(() -> DataSourceExecutionScope.tenant(context));var thread=new Thread(task);thread.start();assertEquals(A,task.get());thread.join();
        assertThrows(IllegalArgumentException.class,()->DataSourceExecutionScope.bind(context,B));
        DataSourceExecutionScope.release(context);assertThrows(IllegalStateException.class,()->DataSourceExecutionScope.tenant(context));
    }
    @Test void recursiveValidationRejectsForeignChildrenAndTheirSources(){
        var sources=new Sources();var store=new Store();var boundary=new FlowDataSourceBoundary(store,sources);
        boundary.validate(A,xml("{\"shape\":\"process\",\"flowId\":\"child-a\"}"));
        assertTrue(sources.checked.contains(A+":source-a"));
        assertThrows(IllegalArgumentException.class,()->boundary.validate(A,xml("{\"shape\":\"process\",\"flowId\":\"child-b\"}")));
        store.content.put("child-a",xml("{\"shape\":\"executeSql\",\"datasourceId\":\"source-b\"}"));
        assertThrows(IllegalArgumentException.class,()->boundary.validate(A,xml("{\"shape\":\"process\",\"flowId\":\"child-a\"}")));
        assertThrows(IllegalArgumentException.class,()->boundary.validate(A,"<!DOCTYPE a [<!ENTITY x SYSTEM 'file:///not-opened'>]><a>&x;</a>"));
    }
    @Test void sqlNodeRejectsWrongSourceBeforeAttemptingConnection()throws Exception{
        var executor=new ExecuteSQLExecutor();field(executor,"sourceBoundary",new FlowDataSourceBoundary(new Store(),new Sources()));
        var context=new CrawlerContext();DataSourceExecutionScope.bind(context,A);
        CrawlerNode node=new CrawlerNode();node.setJsonProperty(new HashMap<>(Map.of("datasourceId","source-b","sql","select 1","statementType","select")));
        assertThrows(IllegalArgumentException.class,()->executor.execute(node,context,new HashMap<>()));
        DataSourceExecutionScope.release(context);
    }
    @Test void subprocessRechecksOwnershipAtExecutionTime()throws Exception{
        var store=new Store();var boundary=new FlowDataSourceBoundary(store,new Sources());
        var executor=new ProcessExecutor();field(executor,"sourceBoundary",boundary);
        var context=new CrawlerContext();DataSourceExecutionScope.bind(context,A);
        store.tenant.put("child-a",B);
        CrawlerNode node=new CrawlerNode();node.setJsonProperty(new HashMap<>(Map.of("flowId","child-a")));
        assertThrows(IllegalArgumentException.class,()->executor.execute(node,context,new HashMap<>()));
        DataSourceExecutionScope.release(context);
    }
    @Test void importUsesTrustedRequestTenantInsteadOfBodyFields()throws Exception{
        var service=new CrawlerFlowService();var sources=new Sources();
        field(service,"dataSourceBoundary",new FlowDataSourceBoundary(new Store(),sources));
        String[] recorded={null};
        var repo=(CrawlerFlowRepository)Proxy.newProxyInstance(getClass().getClassLoader(),new Class[]{CrawlerFlowRepository.class},(p,m,args)->{
            if(m.getName().equals("save")){var flow=(CrawlerFlow)args[0];flow.setId("new-flow");return flow;}
            if(m.getName().equals("setTenant")){recorded[0]=String.valueOf(args[1]);return 1;}
            throw new AssertionError(m.getName());
        });field(service,"repository",repo);
        try(var request=DataSourceExecutionScope.request(A)){
            service.importFlow("name",null,xml("{\"shape\":\"executeSql\",\"datasourceId\":\"source-a\",\"tenantId\":\"tenant-b\"}"));
        }
        assertEquals(A,recorded[0]);assertTrue(sources.checked.contains(A+":source-a"));
    }
    @Test void saveAndAssignValidateSourcesBeforeAnyWrite()throws Exception{
        var service=new CrawlerFlowService();field(service,"dataSourceBoundary",new FlowDataSourceBoundary(new Store(),new Sources()));
        var persisted=new CrawlerFlow("flow","name");persisted.setXml(xml("{\"shape\":\"executeSql\",\"datasourceId\":\"source-a\"}"));
        int[] writes={0};
        var repo=(CrawlerFlowRepository)Proxy.newProxyInstance(getClass().getClassLoader(),new Class[]{CrawlerFlowRepository.class},(p,m,args)->{
            if(m.getName().equals("findById"))return Optional.of(persisted);
            if(m.getName().equals("setTenant")){writes[0]++;return 1;}
            throw new AssertionError("Unexpected repository write: "+m.getName());
        });field(service,"repository",repo);
        assertThrows(IllegalArgumentException.class,()->service.assignTenant("flow",B));
        var supplied=new CrawlerFlow(null,"name");supplied.setXml(xml("{\"shape\":\"executeSql\",\"datasourceId\":\"source-b\"}"));
        supplied.setTenantId(B);
        assertThrows(IllegalArgumentException.class,()->service.save(supplied,null,"editor",A));
        assertEquals(0,writes[0]);
    }
}
