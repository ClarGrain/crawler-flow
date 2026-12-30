package org.crawler.flow.core.service;

import static org.junit.jupiter.api.Assertions.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

class FlowVersionRollbackTransactionTest {
    static class Jdbc extends JdbcTemplate {
        final List<String> writes=new ArrayList<>();
        String versionCron;
        @Override public List<Map<String,Object>> queryForList(String sql,Object...args){return List.of(Map.of("name","before","xml","<mxGraphModel/>","cron","0 0 9 * * ?"));}
        @Override @SuppressWarnings("unchecked") public <T>T queryForObject(String sql,Class<T> type,Object...args){return type==String.class?(T)"0 30 8 * * ?":(T)Integer.valueOf(8);}
        @Override public int update(String sql,Object...args){writes.add(sql);if(sql.startsWith("insert into sp_flow_version"))versionCron=(String)args[5];return 1;}
    }
    @Test void rollbackMutationAndVersionWriteShareTransactionalBoundary()throws Exception{
        var method=FlowVersionService.class.getMethod("rollback",String.class,int.class,String.class);
        assertNotNull(method.getAnnotation(Transactional.class));
        var jdbc=new Jdbc();assertEquals(9,new FlowVersionService(jdbc).rollback("flow",2,"editor"));
        assertEquals("0 30 8 * * ?",jdbc.versionCron);
        assertEquals(2,jdbc.writes.size());
        assertTrue(jdbc.writes.get(0).startsWith("update sp_flow set name=?,xml=?"));
        assertTrue(jdbc.writes.get(1).startsWith("insert into sp_flow_version"));
    }
}
