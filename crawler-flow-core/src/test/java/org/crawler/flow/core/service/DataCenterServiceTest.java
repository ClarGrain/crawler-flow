package org.crawler.flow.core.service;

import static org.junit.jupiter.api.Assertions.*;
import java.util.*;
import org.junit.jupiter.api.Test;

class DataCenterServiceTest {
    static class FakeJdbc extends org.springframework.jdbc.core.JdbcTemplate {
        long count=2;
        @Override @SuppressWarnings("unchecked") public <T>T queryForObject(String sql,Class<T> type,Object...args){
            long value=sql.contains("from sp_flow")?("tenant-a".equals(args[1])?1:0):count;
            return (T)Long.valueOf(value);
        }
        @Override public java.util.List<java.util.Map<String,Object>> queryForList(String sql,Object...args){
            if(sql.contains("json_table"))return List.of(Map.of("field_name","id"),Map.of("field_name","price"));
            if(sql.contains("locate"))return List.of(Map.of("data_json","{\"id\":\"a\",\"price\":2}"));
            if(sql.contains("decimal"))return List.of(Map.of("data_json","{\"id\":\"b\",\"price\":10}"));
            return List.of(Map.of("data_json","{\"id\":\"a\",\"price\":2}"),Map.of("data_json","{\"id\":\"b\",\"price\":10}"));
        }
        @Override public int update(String sql,Object...args){return (int)count;}
    }
    @Test void rowScopeSearchAndNumericOrderingAreBoundedByTenant(){
        var service=new DataCenterService(new FakeJdbc());
        assertThrows(IllegalArgumentException.class,()->service.rows("tenant-b","flow",null,"",null,false,1,50));
        var result=service.rows("tenant-a","flow",null,"","price",true,1,1);
        assertEquals(2,((Number)result.get("total")).intValue());
        var first=(Map<?,?>)((List<?>)result.get("rows")).get(0);
        assertEquals(10,((Number)first.get("price")).intValue());
        assertEquals(1,((List<?>)service.rows("tenant-a","flow",null,"a",null,false,1,50).get("rows")).size());
    }
    @Test void cleanupTokenIsTenantBoundSingleUseAndCountsRechecked(){
        var jdbc=new FakeJdbc();var service=new DataCenterService(jdbc);
        String date=java.time.LocalDate.now().minusDays(5).toString();
        var preview=service.cleanupPreview("tenant-a","flow",date);
        String wrongTenantToken=(String)preview.get("token");
        assertThrows(IllegalArgumentException.class,()->service.cleanup("tenant-b",wrongTenantToken,2));
        preview=service.cleanupPreview("tenant-a","flow",date);
        String token=(String)preview.get("token");
        assertEquals(2,service.cleanup("tenant-a",token,2).get("deleted"));
        assertThrows(IllegalArgumentException.class,()->service.cleanup("tenant-a",token,2));
        var stale=service.cleanupPreview("tenant-a","flow",date);jdbc.count=3;
        assertThrows(IllegalArgumentException.class,()->service.cleanup("tenant-a",(String)stale.get("token"),2));
        assertThrows(IllegalArgumentException.class,()->service.cleanupPreview("tenant-a","flow",java.time.LocalDate.now().toString()));
    }

    @Test void comparesByUniqueKeyAndRejectsDuplicateKeys() {
        var before=List.<Map<String,Object>>of(Map.of("id","a","price",10),Map.of("id","b","price",20));
        var after=List.<Map<String,Object>>of(Map.of("id","a","price",11),Map.of("id","c","price",30));
        var diff=DataCenterService.compareRows(before,after,"id");
        assertEquals(1,((List<?>)diff.get("added")).size());
        assertEquals(1,((List<?>)diff.get("removed")).size());
        assertEquals(1,((List<?>)diff.get("changed")).size());
        assertThrows(IllegalArgumentException.class,()->DataCenterService.compareRows(before,List.of(after.get(0),after.get(0)),"id"));
        assertThrows(IllegalArgumentException.class,()->DataCenterService.compareRows(before,List.of(Map.of("price",1)),"id"));
    }
    @Test void cleanupRequiresFreshSingleUseTokenAndTenant() {
        var service=new DataCenterService(null);
        assertThrows(IllegalArgumentException.class,()->service.cleanup("other","missing",0));
    }
}
