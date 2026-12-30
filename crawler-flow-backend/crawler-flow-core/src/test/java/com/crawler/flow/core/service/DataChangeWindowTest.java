package com.crawler.flow.core.service;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import static org.junit.jupiter.api.Assertions.*;

class DataChangeWindowTest {
    @Test void threeCompletedBatchesCreateTwoComparisonsWithinOneSweep(){
        List<String> calls=new ArrayList<>();
        var db=new JdbcTemplate(){
            @Override public List<Map<String,Object>> queryForList(String query){
                return List.of(Map.of("flow_id","f","tenant_id","t","key_field","id","value_field","amount",
                        "name","test","threshold_percent",5));
            }
            @Override public List<Map<String,Object>> queryForList(String sql,Object...args){
                if(sql.contains("lag("))return List.of(Map.of("previous_id","first","id","middle"),
                        Map.of("previous_id","middle","id","last"));
                return List.of(Map.of("id","last"),Map.of("id","middle"));
            }
            @Override public <T> T queryForObject(String s,Class<T> type,Object...args){return type.cast(0L);}
            @Override public Map<String,Object> queryForMap(String s,Object...args){return Map.of();}
            @Override public int update(String s,Object...args){return 1;}
        };
        var comparisons=new DataComparisonService(db,null){
            @Override public Map<String,Object> create(String tenant,String flow,String before,String after,String key){
                calls.add(before+"->"+after);
                return Map.of("comparisonId","job","changed",List.of(),"pages",1);
            }
        };
        new DataChangeService(db,null,comparisons).check();
        assertEquals(List.of("first->middle","middle->last"),calls);
    }
}
