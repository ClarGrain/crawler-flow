package org.crawler.flow.core.executor.shape;
import static org.junit.jupiter.api.Assertions.*;
import java.math.BigDecimal;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.crawler.flow.context.CrawlerContext;
import org.crawler.flow.model.CrawlerNode;

class NativeDataNodesTest {
    @Test void mapsFieldsAndConvertsWithoutMutatingSource(){
        Map<String,Object> source=new LinkedHashMap<>(Map.of("title","book","price","12.50","enabled","1"));
        Map<String,Object> result=FieldMapExecutor.mapRow(source,Map.of("名称","title","金额",Map.of("from","price","type","number"),"启用",Map.of("from","enabled","type","boolean"),"缺省",Map.of("from","missing","default",0)));
        assertEquals("book",result.get("名称"));assertEquals(new BigDecimal("12.50"),result.get("金额"));assertEquals(true,result.get("启用"));assertEquals(0,result.get("缺省"));assertEquals(3,source.size());
    }
    @Test void invalidConversionsFailExplicitly(){assertThrows(IllegalArgumentException.class,()->FieldMapExecutor.mapRow(Map.of("n","NaN"),Map.of("n",Map.of("from","n","type","number"))));}
    @Test void literalDelimiterHasNoRegexMeaning(){assertEquals(List.of("a","","b"),ListToolsExecutor.convert("a.*.*b","split",".*"));}
    @Test void splitPreservesTrailingEmpty(){assertEquals(List.of("a",""),ListToolsExecutor.convert("a,","split",","));}
    @Test void joinPreservesEmptyValues(){assertEquals(",a,",ListToolsExecutor.convert(Arrays.asList("","a",null),"join",","));}
    @Test void oneLevelMergePreservesOrder(){assertEquals(List.of(1,2,3),ListToolsExecutor.convert(List.of(List.of(1,2),List.of(3)),"flatten",","));}
    @Test void unsafeSizeAndModesAreRejected(){assertThrows(IllegalArgumentException.class,()->ListToolsExecutor.convert("a","split",""));assertThrows(IllegalArgumentException.class,()->ListToolsExecutor.convert("x".repeat(1000001),"split",","));assertThrows(IllegalArgumentException.class,()->ListToolsExecutor.convert(List.of(1),"regex",","));assertThrows(IllegalArgumentException.class,()->ListToolsExecutor.convert(",".repeat(10001),"split",","));}
    @Test void nodesExecuteWithExistingExpressionVariables(){
        var variables=new HashMap<String,Object>();variables.put("source",Map.of("name","book"));
        var node=new CrawlerNode();node.setJsonProperty(new HashMap<>(Map.of("map-source","source","map-fields","{\"名称\":\"name\"}","map-target","mapped")));
        new FieldMapExecutor((expression,vars)->vars.get(expression)).execute(node,new CrawlerContext(),variables);
        assertEquals(Map.of("名称","book"),variables.get("mapped"));
        node.setJsonProperty(new HashMap<>(Map.of("list-source","text","list-operation","split","list-delimiter",",","list-target","parts")));variables.put("text","a,b");
        new ListToolsExecutor((expression,vars)->vars.get(expression)).execute(node,new CrawlerContext(),variables);assertEquals(List.of("a","b"),variables.get("parts"));
    }
    @Test void delayIsBoundedAndInterruptible(){var node=new CrawlerNode();node.setJsonProperty(new HashMap<>(Map.of("delay-ms","60001")));assertThrows(IllegalArgumentException.class,()->new DelayExecutor().execute(node,new CrawlerContext(),new HashMap<>()));node.setJsonProperty(new HashMap<>(Map.of("delay-ms","0")));new DelayExecutor().execute(node,new CrawlerContext(),new HashMap<>());var cancelled=new CrawlerContext();cancelled.setRunning(false);assertThrows(java.util.concurrent.CancellationException.class,()->new DelayExecutor().execute(node,cancelled,new HashMap<>()));}
}
