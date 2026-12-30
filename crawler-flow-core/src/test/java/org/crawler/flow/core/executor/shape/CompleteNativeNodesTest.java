package org.crawler.flow.core.executor.shape;
import static org.junit.jupiter.api.Assertions.*;
import java.util.*;
import java.io.*;
import org.junit.jupiter.api.Test;
import org.crawler.flow.context.CrawlerContext;
import org.crawler.flow.model.CrawlerNode;
class CompleteNativeNodesTest {
 @Test void regexExtractsBoundedCapture(){assertEquals(List.of("1234","5678"),RegexExtractExecutor.extract("id1234 id5678","([0-9]{4})",1));}
 @Test void rejectsUnboundedAndNestedPatterns(){
  for(String regex:List.of("(a+)+","(a|b)","(a{999}){999}","[a-z]*","a{999999}"))assertThrows(IllegalArgumentException.class,()->RegexExtractExecutor.extract("a",regex,0));
 }
 @Test void checksGroupsAndInputLimits(){
  assertThrows(IllegalArgumentException.class,()->RegexExtractExecutor.extract("a","a",2));
  assertThrows(IllegalArgumentException.class,()->RegexExtractExecutor.extract("a".repeat(100001),"a",0));
 }
 @Test void paginationHasFixedLimitAndProgression(){assertEquals(List.of(1,3,5),PaginationExecutor.pages(1,5,2));assertThrows(IllegalArgumentException.class,()->PaginationExecutor.pages(0,10000,1));assertThrows(IllegalArgumentException.class,()->PaginationExecutor.pages(1,5,0));}
 @Test void supportedNotificationPayloadsAreLiteral(){
  assertEquals(Map.of("msg_type","text","content",Map.of("text","hello")),ChannelNotifyExecutor.payload("feishu","hello"));
  assertEquals("text",ChannelNotifyExecutor.payload("wecom","hello").get("msgtype"));
  assertThrows(IllegalArgumentException.class,()->ChannelNotifyExecutor.payload("shell","x"));
 }
 @Test void boundedAttachmentDoesNotFetchAnything()throws Exception{
  assertEquals("hello",new String(AttachmentExecutor.bounded(new ByteArrayInputStream("hello".getBytes()),new CrawlerContext())));
  assertThrows(IOException.class,()->AttachmentExecutor.bounded(new ByteArrayInputStream(new byte[AttachmentExecutor.MAX_BYTES+1]),new CrawlerContext()));
 }
 @Test void conditionRequiresBoolean(){
  var vars=new HashMap<String,Object>();var node=new CrawlerNode();node.setJsonProperty(new HashMap<>(Map.of("condition-expression","test","condition-target","ok")));
  new ConditionExecutor((e,v)->true).execute(node,new CrawlerContext(),vars);assertEquals(true,vars.get("ok"));
  assertThrows(IllegalArgumentException.class,()->new ConditionExecutor((e,v)->"true").execute(node,new CrawlerContext(),vars));
 }
}
