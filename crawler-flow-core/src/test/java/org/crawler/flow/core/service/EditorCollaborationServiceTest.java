package org.crawler.flow.core.service;
import static org.junit.jupiter.api.Assertions.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.crawler.flow.core.model.CrawlerFlow;
class EditorCollaborationServiceTest{
 static final String XML="<mxGraphModel><root><mxCell id=\"0\"/></root></mxGraphModel>";
 static class Flows extends CrawlerFlowService{
  int saves;
  @Override public void save(CrawlerFlow flow,String remark,String actor,String tenant){saves++;flow.setId("saved");}
 }
 @Test void conflictDoesNotMutateCurrentDefinition(){
  var flows=new Flows();
  var service=new EditorCollaborationService(new JdbcTemplate(){@Override @SuppressWarnings("unchecked") public <T>List<T> queryForList(String sql,Class<T> type,Object...args){assertTrue(sql.endsWith("for update"));return (List<T>)List.of(XML);}},flows);
  var result=service.save("tenant","user","one","name",XML,"bad");
  assertEquals(true,result.get("conflict"));assertEquals(0,flows.saves);assertEquals(XML,result.get("xml"));
 }
 @Test void matchingVersionWritesOnce(){
  var flows=new Flows();
  var service=new EditorCollaborationService(new JdbcTemplate(){@Override @SuppressWarnings("unchecked") public <T>List<T> queryForList(String sql,Class<T> type,Object...args){return (List<T>)List.of(XML);}},flows);
  assertEquals("saved",service.save("tenant","user","one","name",XML,EditorCollaborationService.revision(XML)).get("id"));assertEquals(1,flows.saves);
 }
 @Test void serverDraftPreservesBaseAndRejectsStaleUpload(){
  var stored=new java.util.concurrent.atomic.AtomicReference<String>(com.alibaba.fastjson2.JSON.toJSONString(Map.of("xml",XML,"baseXml",XML)));
  var writes=new java.util.concurrent.atomic.AtomicInteger();
  var jdbc=new JdbcTemplate(){
   @Override public List<Map<String,Object>> queryForList(String sql,Object...args){
    assertEquals("tenant",args[0]);assertEquals("user",args[1]);
    return List.of(new HashMap<>(Map.of("xml",stored.get(),"revision","base")));
   }
   @Override @SuppressWarnings("unchecked") public <T>List<T> queryForList(String sql,Class<T> type,Object...args){return (List<T>)List.of(stored.get());}
   @Override public int update(String sql,Object...args){writes.incrementAndGet();stored.set((String)args[0]);return 1;}
  };
  var service=new EditorCollaborationService(jdbc,new Flows());
  var draft=service.draft("tenant","user","new");
  assertEquals(XML,draft.get("baseXml"));assertEquals(XML,draft.get("xml"));
  assertThrows(IllegalArgumentException.class,()->service.saveDraft("tenant","user","new",XML,"base","stale",XML));
  assertEquals(0,writes.get());
  service.saveDraft("tenant","user","new",XML.replace("id=\"0\"","id=\"one\""),"base",String.valueOf(draft.get("draftRevision")),XML);
  assertEquals(1,writes.get());assertEquals(XML,service.draft("tenant","user","new").get("baseXml"));
 }
 @Test void xmlAndDraftKeysAreBounded(){
  assertThrows(IllegalArgumentException.class,()->EditorCollaborationService.validate("<!DOCTYPE x [<!ENTITY ext SYSTEM 'file:///no'>]><mxGraphModel><root/></mxGraphModel>"));
  assertThrows(IllegalArgumentException.class,()->EditorCollaborationService.key("../other"));
  assertEquals(64,EditorCollaborationService.revision(XML).length());
 }
}
