package com.crawler.flow.core.service;

import com.crawler.flow.core.model.ExecutionOutput;
import com.crawler.flow.model.CrawlerOutput;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class LegacyTrialRestoreTest {
    @Test void onlyCompleteOwnedSuccessfulLegacyRowsCanBeRestoredWithoutRewriting() throws Exception {
        var originalRows=new ArrayList<ExecutionOutput>();
        var marker=new boolean[1];
        var gate=new int[1];
        var db=new JdbcTemplate(){
            @Override public List<Map<String,Object>> queryForList(String sql,Object... args) {
                if(sql.contains("join sp_flow")) {
                    if(!"tenant".equals(args[1])||marker[0])return List.of();
                    return List.of(Map.of("flow_id","f","flow_name","Flow","status","SUCCESS","output_count",1));
                }
                assertTrue(sql.contains("sp_execution_output"));
                return List.of(Map.of("node_id","n","node_name","Node","data_json","{\"name\":\"old\"}"));
            }
            @Override public <T>T queryForObject(String sql,Class<T> type,Object... args){
                assertTrue(sql.contains("count(*) from sp_execution_output"));
                return type.cast(1L);
            }
            @Override public int update(String sql,Object... args){
                assertTrue(sql.contains("insert into sp_trial_result"));
                assertTrue(sql.contains("'FORMAL'")); assertFalse(marker[0]);
                marker[0]=true; return 1;
            }
        };
        var service=new TrialResultService(db,new OutputTruncationSafetyTest().service(originalRows,10),
            new DataQualityAcceptanceService(null,null){
                @Override public void beforePersist(String flow,List<CrawlerOutput> rows){
                    assertEquals("old",rows.get(0).getValues().get(0));gate[0]++;
                }
            });
        assertThrows(IllegalArgumentException.class,()->service.legacyPreview("legacy","other",1));
        assertEquals(true,service.legacyPreview("legacy","tenant",1).get("eligible"));
        assertThrows(IllegalArgumentException.class,()->service.restoreLegacy("legacy","tenant",2));
        assertEquals("FORMAL",service.restoreLegacy("legacy","tenant",1).get("status"));
        assertTrue(marker[0]);assertEquals(1,gate[0]);assertTrue(originalRows.isEmpty());
        assertThrows(IllegalArgumentException.class,()->service.restoreLegacy("legacy","tenant",1));
    }
}
