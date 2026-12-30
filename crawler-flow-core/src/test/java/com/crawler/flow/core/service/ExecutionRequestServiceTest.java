package com.crawler.flow.core.service;

import com.alibaba.fastjson2.JSON;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ExecutionRequestServiceTest {
    @Test void keepsBusinessJsonAndRedactsNestedCredentials() {
        String safe=ExecutionRequestService.redactBody("{\"title\":\"商品目录\",\"price\":12.5,\"items\":[{\"password\":\"secret-value\",\"access_token\":\"token-value\",\"description\":\"Bearer abc123\"}],\"email\":\"private@example.test\"}");
        assertEquals("商品目录",JSON.parseObject(safe).getString("title"));
        assertEquals(12.5,JSON.parseObject(safe).getDouble("price"));
        assertFalse(safe.contains("secret-value"));assertFalse(safe.contains("token-value"));
        assertFalse(safe.contains("abc123"));assertFalse(safe.contains("private@example.test"));
    }
    @Test void keepsHtmlBodyButRemovesExecutableAndSensitiveElements() {
        String safe=ExecutionRequestService.redactBody("<html><script>privateScript</script><h1 onclick='leak()'>目录</h1><p data-token='hidden'>商品正文</p><form><input value='secret'><p>privateForm</p></form><a href='https://example.test/?token=hidden'>说明</a><iframe>privateFrame</iframe></html>");
        assertTrue(safe.contains("目录"));assertTrue(safe.contains("商品正文"));assertTrue(safe.contains("<h1>"));
        for(String value:new String[]{"privateScript","privateForm","privateFrame","onclick","hidden","href","secret"})assertFalse(safe.contains(value),value);
    }
    @Test void textAndLargeResponsesRemainUsefulAndBounded() {
        String safe=ExecutionRequestService.redactBody("result password=private-password email=someone@example.test account='private account'");
        assertTrue(safe.contains("result"));assertFalse(safe.contains("private-password"));assertFalse(safe.contains("someone@example.test"));assertFalse(safe.contains("private account"));
        String large=ExecutionRequestService.redactBody("商品正文".repeat(20000));
        assertTrue(large.startsWith("商品正文"));assertTrue(large.endsWith("[truncated]"));
        assertTrue(large.length()<=ExecutionRequestService.MAX_BODY);
        String array=ExecutionRequestService.redactBody(java.util.stream.IntStream.range(0,110).boxed().toList().toString());
        assertTrue(array.contains("truncated"));
        String json=ExecutionRequestService.redactBody("{\"title\":\"目录\",\"password\":\"secret\",\"body\":\""+"正文".repeat(40000)+"\"}");
        assertTrue(json.contains("目录"));assertFalse(json.contains("secret"));assertTrue(json.endsWith("[truncated]"));
    }
    @Test void redactCredentialsInPlainTextHtmlAndMultilineFields() {
        for (String label : new String[]{"credential=", "密码：", "身份证:", "access_token=", "api-key:", "账号："}) {
            String raw=label+"privateValue";
            assertFalse(ExecutionRequestService.redactBody(raw).contains("privateValue"), label);
            assertFalse(ExecutionRequestService.redactBody("<p>"+raw+"</p>").contains("privateValue"), label);
        }
        assertTrue(ExecutionRequestService.sensitiveKey("text\npassword=secret"));
    }

    @Test void urlsNeverStoreQueryOrEmbeddedCredentials() {
        assertEquals("https://example.test/[path omitted]",ExecutionRequestService.redactUrl("https://name:secret@example.test/private?token=private"));
        assertTrue(ExecutionRequestService.sensitiveUrl("https://example.test/?access_token=secret"));
        assertTrue(ExecutionRequestService.sensitiveUrl("https://name:secret@example.test/"));
        assertFalse(ExecutionRequestService.sensitiveUrl("https://example.test/items?page=1"));
    }

    @Test void boundsEachExecutionAndKeepsRetryAttemptsWithoutGlobalQuota() {
        java.util.List<Object[]> rows=new java.util.ArrayList<>();
        java.util.List<String> sqls=new java.util.ArrayList<>();
        var jdbc=new org.springframework.jdbc.core.JdbcTemplate(){
            @Override public <T> java.util.List<T> queryForList(String sql,Class<T> type,Object...args){
                sqls.add(sql);return java.util.List.of(type.cast(args[0]));
            }
            @Override public <T> T queryForObject(String sql,Class<T> type,Object...args){
                sqls.add(sql);
                long count=rows.stream().filter(row->row[1].equals(args[0]) && (args.length<2 || row[2].equals(args[1]))).count();
                return type==Long.class?type.cast(Long.valueOf(count)):type.cast(Integer.valueOf((int)count));
            }
            @Override public int update(String sql,Object...args){sqls.add(sql);rows.add(args);return 1;}
        };
        var manager=new org.springframework.transaction.PlatformTransactionManager(){
            public org.springframework.transaction.TransactionStatus getTransaction(org.springframework.transaction.TransactionDefinition d){return new org.springframework.transaction.support.SimpleTransactionStatus();}
            public void commit(org.springframework.transaction.TransactionStatus status){}
            public void rollback(org.springframework.transaction.TransactionStatus status){}
        };
        var service=new ExecutionRequestService(jdbc,manager);
        var context=new com.crawler.flow.context.CrawlerContext();
        var node=new com.crawler.flow.model.CrawlerNode();node.setNodeId("node-a");node.setNodeName("请求");
        service.bind(context,"execution-a");
        for(int i=0;i<ExecutionRequestService.MAX_ROWS+1;i++)
            ExecutionRequestService.record(context,node,"GET","https://example.test/items",i==0?503:200,"正文",System.currentTimeMillis(),null);
        assertEquals(ExecutionRequestService.MAX_ROWS,rows.size());
        assertEquals(1,rows.get(0)[5]);assertEquals(2,rows.get(1)[5]);
        assertEquals(false,rows.get(0)[9]);assertEquals(true,rows.get(1)[9]);
        service.unbind(context);
        ExecutionRequestService.record(context,node,"GET","https://example.test",200,"正文",0,null);
        assertEquals(ExecutionRequestService.MAX_ROWS,rows.size());
        service.bind(context,"execution-b");
        ExecutionRequestService.record(context,node,"GET","https://example.test",200,"正文",0,null);
        service.unbind(context);
        assertEquals(ExecutionRequestService.MAX_ROWS+1,rows.size());
        assertTrue(sqls.stream().noneMatch(sql->sql.contains("sp_request_trace_quota")));
        assertTrue(sqls.stream().filter(sql->sql.contains("count(*)")).allMatch(sql->sql.contains("execution_id=?")));
    }
    @Test void tenantDenialHappensBeforeReadingRequestRows() {
        var jdbc=new org.springframework.jdbc.core.JdbcTemplate(){
            @Override public <T>T queryForObject(String sql,Class<T> type,Object...args){
                assertTrue(sql.contains("tenant_id"));assertEquals("foreign",args[1]);return type.cast(0L);
            }
            @Override public java.util.List<java.util.Map<String,Object>> queryForList(String sql,Object...args){
                fail("must not read request bodies across tenants");return java.util.List.of();
            }
        };
        var service=new ExecutionRequestService(jdbc,new org.springframework.transaction.support.AbstractPlatformTransactionManager(){
            protected Object doGetTransaction(){return new Object();}
            protected void doBegin(Object transaction,org.springframework.transaction.TransactionDefinition definition){}
            protected void doCommit(org.springframework.transaction.support.DefaultTransactionStatus status){}
            protected void doRollback(org.springframework.transaction.support.DefaultTransactionStatus status){}
        });
        assertThrows(IllegalArgumentException.class,()->service.list("foreign","execution",1,20));
        assertThrows(IllegalArgumentException.class,()->service.detail("foreign","execution","request"));
    }

    @Test void onlyCredentialBearingRequestsSuppressTheirResponse() throws Exception {
        var check=com.crawler.flow.core.io.HttpRequest.class.getDeclaredMethod("highRiskTrace",java.util.Map.class,String.class);
        check.setAccessible(true);
        var normal=com.crawler.flow.core.io.HttpRequest.create().data("{\"title\":\"sample\"}");
        assertEquals(false,check.invoke(normal,java.util.Map.of(),"https://example.test/items"));
        assertEquals(true,check.invoke(normal,java.util.Map.of("session","secret"),"https://example.test/items"));
        var credentials=com.crawler.flow.core.io.HttpRequest.create().header("Custom-Key","secret").traceSensitive(true);
        assertEquals(true,check.invoke(credentials,java.util.Map.of(),"https://example.test/items"));
        var password=com.crawler.flow.core.io.HttpRequest.create().data("{\"password\":\"secret\"}");
        assertEquals(true,check.invoke(password,java.util.Map.of(),"https://example.test/items"));
    }
}
