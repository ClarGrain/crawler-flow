package com.crawler.flow.core.service;

import static org.junit.jupiter.api.Assertions.*;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

class OperationsWindowTest {
    @Test void everyExpectedFireIsCheckedEvenWhenFirstOneRan() {
        var initial=Timestamp.from(Instant.parse("2026-01-01T00:00:00Z"));
        class Database extends JdbcTemplate {
            int alarms;
            Timestamp cursor=initial;
            @Override public List<Map<String,Object>> queryForList(String sql) {
                return List.of(Map.of("id","id","tenant_id","t","enabled","1","name","demo","cron","* * * * * ?","grace_minutes",1));
            }
            @Override public <T>T queryForObject(String sql,Class<T> type,Object...args) {
                if(type==Timestamp.class)return type.cast(cursor);
                return type.cast(((Date)args[1]).getTime()==initial.getTime()+1000 ? 1:0);
            }
            @Override public int update(String sql,Object...args) {
                if(sql.contains("sp_alert_record"))alarms++;
                else if(sql.contains("set last_checked"))cursor=(Timestamp)args[0];
                return 1;
            }
            @Override public int update(String sql){return 0;}
        }
        var db=new Database();
        var schedule=new FlowScheduleService(db){
            @Override public Date nextFire(String id,String cron,Date after){
                long t=after.getTime()+1000;
                return t<=initial.getTime()+3000?new Date(t):null;
            }
        };
        var routing=new AlertRoutingService(db,schedule,null,true);
        routing.reconcile();
        assertEquals(2,db.alarms);
        routing.reconcile();
        assertEquals(2,db.alarms);
    }

    @Test void notYetDueArchivesDoNotBlockTheNextPage(){
        class Database extends JdbcTemplate {
            String selection;
            @Override public List<Map<String,Object>> queryForList(String sql,Object...args){
                selection=sql.toLowerCase(Locale.ROOT);return List.of();
            }
        }
        var db=new Database();
        new DataLifecycleService(db,null,null).due();
        assertNotNull(db.selection);
        assertTrue(db.selection.contains("last_archive") && db.selection.contains("retention_days"));
    }
}
