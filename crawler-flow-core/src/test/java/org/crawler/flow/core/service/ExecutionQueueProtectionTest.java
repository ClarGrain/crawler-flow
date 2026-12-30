package org.crawler.flow.core.service;
import static org.junit.jupiter.api.Assertions.*;
import java.lang.reflect.Field;
import java.util.*;
import org.crawler.flow.core.model.CrawlerFlow;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

class ExecutionQueueProtectionTest {
 static class Jdbc extends JdbcTemplate {
  Object[] inserted;
  @Override public <T>T queryForObject(String sql,Class<T> type){return type.cast(Long.valueOf(1000));}
  @Override public int update(String sql,Object...args){if(sql.contains("insert into sp_execution_queue"))inserted=args;return 1;}
 }
 static void crypto(ExecutionQueueJournal q,CredentialCrypto c)throws Exception{
  Field f=ExecutionQueueJournal.class.getDeclaredField("crypto");f.setAccessible(true);f.set(q,c);
 }
 @Test void persistentKeyEncryptsBothXmlAndParametersAndRoundTrips()throws Exception{
  Jdbc jdbc=new Jdbc();ExecutionQueueJournal q=new ExecutionQueueJournal(jdbc);
  CredentialCrypto crypto=new CredentialCrypto("test-queue-key-only","test-previous-key-only",false);crypto(q,crypto);
  CrawlerFlow flow=new CrawlerFlow("f","demo");flow.setXml("<mxGraphModel><fixture>private-value</fixture></mxGraphModel>");
  q.queued("run",flow,Map.of("apiToken","fixture-token-only"),"MANUAL",null);
  assertEquals("ENCRYPTED",q.payloadProtection());
  assertTrue(((String)jdbc.inserted[3]).startsWith("v2:"));assertFalse(((String)jdbc.inserted[3]).contains("private-value"));
  assertTrue(((String)jdbc.inserted[4]).startsWith("v2:"));assertFalse(((String)jdbc.inserted[4]).contains("fixture-token"));
  assertEquals(flow.getXml(),crypto.decrypt((String)jdbc.inserted[3]));
  assertTrue(crypto.decrypt((String)jdbc.inserted[4]).contains("fixture-token-only"));
 }
 @Test void missingPersistentKeyNeverWritesPlaintextOrClaimsDurability(){
  Jdbc jdbc=new Jdbc();ExecutionQueueJournal q=new ExecutionQueueJournal(jdbc);
  CrawlerFlow flow=new CrawlerFlow("f","demo");flow.setXml("fixture-private-xml");
  q.queued("run",flow,Map.of("password","fixture-only"),"REST",null);
  assertEquals("MEMORY_ONLY",q.payloadProtection());assertFalse(q.persistentPayloads());
  assertNull(jdbc.inserted[3]);assertNull(jdbc.inserted[4]);
 }
}
