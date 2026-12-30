package com.crawler.flow.core.service;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
class DataCenterFullQueryTest {
 @Test void paginationAndFilterAreAppliedInDatabaseNotAfterASample(){
  List<String> sqls=new ArrayList<>();
  var jdbc=new JdbcTemplate(){
   @Override @SuppressWarnings("unchecked") public <T>T queryForObject(String sql,Class<T> type,Object...args){return (T)(Object)Long.valueOf(sql.contains("count(*)")?6100:1);}
   @Override public List<Map<String,Object>> queryForList(String sql,Object...args){sqls.add(sql);return List.of(Map.of("data_json","{\"value\":\"last\"}"));}
  };
  var result=new DataCenterService(jdbc).rows("default","flow",null,"last","value",false,31,200);
  assertEquals(6100L,result.get("total"));
  assertFalse((Boolean)result.get("limited"));
  assertTrue(sqls.stream().anyMatch(q->q.contains("offset ?")));
  assertTrue(sqls.stream().anyMatch(q->q.contains("data_json")&&q.contains("locate")));
 }
}
