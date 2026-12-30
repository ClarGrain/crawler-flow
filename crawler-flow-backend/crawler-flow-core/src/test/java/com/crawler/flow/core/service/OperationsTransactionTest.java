package com.crawler.flow.core.service;

import static org.junit.jupiter.api.Assertions.*;
import java.lang.reflect.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.*;
import org.springframework.transaction.support.SimpleTransactionStatus;

class OperationsTransactionTest {
    static class Transactions implements PlatformTransactionManager {
        int begins, committed, rolledBack, propagation;
        public TransactionStatus getTransaction(TransactionDefinition definition) {
            begins++;
            assertFalse(definition.isReadOnly());
            propagation=definition.getPropagationBehavior();
            return new SimpleTransactionStatus();
        }
        public void commit(TransactionStatus status){committed++;}
        public void rollback(TransactionStatus status){rolledBack++;}
    }
    static Transactions wire(Object service) throws Exception {
        var field=service.getClass().getDeclaredField("transactions");
        field.setAccessible(true);
        var tx=new Transactions();
        field.set(service,tx);
        return tx;
    }

    @Test void renewalUsesIndependentWritableTransaction() throws Exception {
        var service=new DataLifecycleService(new JdbcTemplate(){
            @Override public int update(String sql,Object...args){return 1;}
        },null,null);
        var tx=wire(service);
        var method=DataLifecycleService.class.getDeclaredMethod("renewArchive",String.class,String.class,String.class);
        method.setAccessible(true);
        method.invoke(service,"test","sample","owner");
        assertEquals(1,tx.committed);
        assertEquals(TransactionDefinition.PROPAGATION_REQUIRES_NEW,tx.propagation);
    }

    @Test void unsuccessfulAlertDoesNotCommitChangeEvent() throws Exception {
        class Storage extends JdbcTemplate {
            boolean event;
            @Override public int update(String sql,Object...args){
                if(sql.contains("insert into sp_data_change_event"))event=true;
                if(sql.contains("insert into sp_alert_record"))throw new IllegalStateException("write rejected");
                return 1;
            }
        }
        var db=new Storage();
        var comparison=new DataComparisonService(db,null){
            @Override public Map<String,Object> create(String tenant,String flow,String before,String after,String key){
                return Map.of("comparisonId","c","changed",List.of(Map.of("before",Map.of("value",20),
                        "after",Map.of("value",30))),"pages",1);
            }
        };
        var service=new DataChangeService(db,null,comparison);
        var tx=wire(service);
        var compare=DataChangeService.class.getDeclaredMethod("compare",Map.class,String.class,String.class,String.class,String.class);
        compare.setAccessible(true);
        var rule=Map.of("name","example","key_field","key","value_field","value","threshold_percent",10);
        var problem=assertThrows(InvocationTargetException.class,()->compare.invoke(service,rule,"flow","tenant","first","second"));
        assertEquals("write rejected",problem.getCause().getMessage());
        assertTrue(db.event);
        assertEquals(1,tx.rolledBack);
        assertEquals(0,tx.committed);
    }
}
