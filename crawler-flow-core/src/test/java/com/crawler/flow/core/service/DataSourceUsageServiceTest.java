package com.crawler.flow.core.service;
import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
class DataSourceUsageServiceTest {
 @Test void protectsReferencedConnectionsInRecycleBin(){
  var service=new DataSourceUsageService(new JdbcTemplate(){
   @Override public List<Map<String,Object>> queryForList(String sql,Object...args){return List.of();}
   @Override public List<Map<String,Object>> queryForList(String sql){
    if(!sql.contains("sp_flow_trash"))return List.of();
    return List.of(Map.of("id","archived","name","test","tenant","default","archived",1,
      "xml","<mxGraphModel><JsonProperty>{\"datasourceId\":\"db1\"}</JsonProperty></mxGraphModel>"));
   }
  });
  assertThrows(IllegalArgumentException.class,()->service.assertUnused("db1"));
  assertEquals(1,service.describe("db1","other").get("otherTenantCount"));
  assertDoesNotThrow(()->service.assertUnused("db2"));
 }
 @Test void matchesOnlyDatasourceReferencesAndFailsClosedOnMalformedXml(){
  assertTrue(DataSourceUsageService.uses("<mxGraphModel><JsonProperty>{\"datasourceId\":\"db1\"}</JsonProperty></mxGraphModel>","db1"));
  assertFalse(DataSourceUsageService.uses("<mxGraphModel><JsonProperty>{\"name\":\"db1\"}</JsonProperty></mxGraphModel>","db1"));
  assertFalse(DataSourceUsageService.uses("<mxGraphModel><JsonProperty>{\"datasourceId\":\"db2\"}</JsonProperty></mxGraphModel>","db1"));
  assertTrue(DataSourceUsageService.uses("broken db1","db1"));
 }
}
