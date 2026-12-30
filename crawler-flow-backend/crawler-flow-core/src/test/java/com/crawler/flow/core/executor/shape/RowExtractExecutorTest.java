package com.crawler.flow.core.executor.shape;

import static org.junit.jupiter.api.Assertions.*;
import java.util.*;
import com.crawler.flow.context.CrawlerContext;
import com.crawler.flow.model.CrawlerNode;
import com.crawler.flow.core.executor.function.ExtractFunctionExecutor;
import org.junit.jupiter.api.Test;

class RowExtractExecutorTest {
    private static final String HTML = "<article class='item'><h2>A</h2><a href='/a'>link</a></article>"
        + "<article class='item'><h2>B</h2></article><article class='item'><h2>C</h2><a href='/c'>link</a></article>";
    private static final String FIELDS = "[{\"name\":\"标题\",\"selector\":\"h2\",\"type\":\"text\"},"
        + "{\"name\":\"链接\",\"selector\":\"a\",\"type\":\"attr\",\"attr\":\"href\"}]";

    @Test void reproducesIndependentListsLosingMissingRowPosition() {
        assertEquals(3, ((List<?>)ExtractFunctionExecutor.selectors(HTML,"h2","text")).size());
        assertEquals(List.of("/a","/c"), ExtractFunctionExecutor.selectors(HTML,"a","attr","href"));
    }
    @Test void missingFieldsStayInTheirOwnContainer() {
        var rows=RowExtractExecutor.extract(HTML,".item",FIELDS,0,new CrawlerContext());
        assertEquals(3,rows.size());
        assertEquals(Map.of("标题","B","链接",""),rows.get(1));
        assertEquals(Map.of("标题","C","链接","/c"),rows.get(2));
    }
    @Test void supportsFirstMatchSelfAndOuterHtml() {
        var rows=RowExtractExecutor.extract("<article data-id='1'><b>A</b><b>B</b></article>","article",
            "[{\"name\":\"id\",\"selector\":\":scope\",\"type\":\"attr\",\"attr\":\"data-id\"},"
            +"{\"name\":\"html\",\"selector\":\"b\",\"type\":\"outerhtml\"}]",0,new CrawlerContext());
        assertEquals(Map.of("id","1","html","<b>A</b>"),rows.get(0));
    }
    @Test void ordinarySelectorsExcludeContainerItself() {
        var rows=RowExtractExecutor.extract("<article class='item'><article>child</article></article>",".item",
            "[{\"name\":\"value\",\"selector\":\"article\",\"type\":\"outerhtml\"}]",0,new CrawlerContext());
        assertEquals("<article>child</article>",rows.get(0).get("value"));
    }
    @Test void scopedChildSelectorsMatchOnlyDirectChildren() {
        var rows=RowExtractExecutor.extract("<article><h2>A</h2><div><h2>B</h2></div></article>","article",
            "[{\"name\":\"value\",\"selector\":\":scope > h2\",\"type\":\"text\"}]",0,new CrawlerContext());
        assertEquals("A",rows.get(0).get("value"));
    }
    @Test void generatedOutputExpressionsExecute() throws Exception {
        var engine=new com.crawler.flow.core.expression.DefaultExpressionEngine();
        var functions=engine.getClass().getDeclaredField("functionExecutors");functions.setAccessible(true);
        functions.set(engine,List.of(new com.crawler.flow.core.executor.function.ListFunctionExecutor()));
        var vars=new HashMap<String,Object>();
        vars.put("rows",RowExtractExecutor.extract(HTML,".item",FIELDS,0,new CrawlerContext()));vars.put("i",1);
        assertEquals(3,engine.execute("${list.length(rows)}",vars));
        assertEquals("B",engine.execute("${rows[i]['标题']}",vars));
        assertEquals("",engine.execute("${rows[i]['链接']}",vars));
    }
    @Test void limitsRowsAndAcceptsNoMatches() {
        assertEquals(1,RowExtractExecutor.extract(HTML,".item",FIELDS,1,new CrawlerContext()).size());
        assertTrue(RowExtractExecutor.extract(HTML,".none",FIELDS,0,new CrawlerContext()).isEmpty());
        assertThrows(IllegalArgumentException.class,()->RowExtractExecutor.extract(HTML,".item",FIELDS,-1,new CrawlerContext()));
    }
    @Test void rejectsBadConfigurationBeforeScanning() {
        for(String fields:List.of("{}","[]","[{}]",FIELDS.replace("attr\"","script\""),FIELDS.replace("链接","标题"),FIELDS.replace("h2","[")))
            assertThrows(IllegalArgumentException.class,()->RowExtractExecutor.extract(HTML,".none",fields,0,new CrawlerContext()),fields);
    }
    @Test void executesWithDefaultResponseAndTargetAndHonorsCancellation() {
        var node=new CrawlerNode();node.setJsonProperty(new HashMap<>(Map.of("row-selector",".item","row-fields",FIELDS)));
        var vars=new HashMap<String,Object>();
        new RowExtractExecutor((expression,v)->{assertEquals("${resp.html}",expression);return HTML;}).execute(node,new CrawlerContext(),vars);
        assertEquals(3,((List<?>)vars.get("rows")).size());
        node.setJsonProperty(new HashMap<>(Map.of("row-selector",".item","row-fields",FIELDS,"row-target","items","row-limit","1")));
        new RowExtractExecutor((expression,v)->HTML).execute(node,new CrawlerContext(),vars);
        assertEquals(1,((List<?>)vars.get("items")).size());
        var cancelled=new CrawlerContext();cancelled.setRunning(false);
        assertThrows(java.util.concurrent.CancellationException.class,()->RowExtractExecutor.extract(HTML,".item",FIELDS,0,cancelled));
    }
}
