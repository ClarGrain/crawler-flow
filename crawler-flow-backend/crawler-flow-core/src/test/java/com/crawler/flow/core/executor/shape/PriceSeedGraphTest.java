package com.crawler.flow.core.executor.shape;

import com.crawler.flow.context.CrawlerContext;
import com.crawler.flow.core.expression.ExpressionTemplate;
import com.crawler.flow.core.expression.ExpressionTemplateContext;
import com.crawler.flow.core.executor.function.DateFunctionExecutor;
import com.crawler.flow.core.executor.function.ListFunctionExecutor;
import com.crawler.flow.core.executor.function.StringFunctionExecutor;
import com.crawler.flow.core.utils.CrawlerFlowUtils;
import com.crawler.flow.model.CrawlerNode;
import org.apache.commons.text.StringEscapeUtils;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class PriceSeedGraphTest {
    private static final String ID = "f0a67f17ee1a498a9b2f4ca30556f3c3";
    private static final String PUBLISHED = "{\"count\":1,\"list\":[{\"prodName\":\"大白菜\",\"avgPrice\":1.25,\"pubDate\":\"2026-12-30 00:00:00\"}]}";

    private Map<String,CrawlerNode> nodes() throws Exception {
        Path dir = Path.of("").toAbsolutePath();
        while (dir != null && !Files.isRegularFile(dir.resolve("db/crawlerflow.sql"))) {
            dir = dir.getParent();
        }
        assertNotNull(dir, "Cannot locate installed seed SQL");
        String row = Files.readAllLines(dir.resolve("db/crawlerflow.sql")).stream()
                .filter(line -> line.startsWith("INSERT INTO `sp_flow`") && line.contains(ID))
                .findFirst().orElseThrow();
        int start = row.indexOf("'<mxGraphModel>") + 1;
        int end = row.lastIndexOf("</mxGraphModel>") + "</mxGraphModel>".length();
        assertTrue(start > 0 && end > start, "Seed graph must be present");
        String xml = StringEscapeUtils.unescapeJava(row.substring(start, end));
        CrawlerNode root = CrawlerFlowUtils.loadXMLFromString(xml);
        Map<String,CrawlerNode> nodes = new HashMap<>();
        var queue = new ArrayDeque<CrawlerNode>();
        queue.add(root);
        while (!queue.isEmpty()) {
            CrawlerNode node = queue.remove();
            if (nodes.putIfAbsent(node.getNodeId(), node) == null) {
                queue.addAll(node.getNextNodes());
            }
        }
        return nodes;
    }

    private Object evaluate(String expression, Map<String,Object> variables) {
        return ExpressionTemplate.create(expression).render(new ExpressionTemplateContext(variables)
                .set("list", new ListFunctionExecutor())
                .set("string", new StringFunctionExecutor())
                .set("date", new DateFunctionExecutor()));
    }

    private void process(CrawlerNode node, Map<String,Object> vars, String body) {
        JsonApiExecutor.processBody(node, new CrawlerContext(), vars,
                "http://www.xinfadi.com.cn/getPriceData.html", 200, body);
    }

    @Test
    void publishedTodaySkipsFallbackAndPreservesDateField() throws Exception {
        var nodes = nodes();
        var today = nodes.get("5");
        var output = nodes.get("7");
        var fallback = nodes.get("9");
        var vars = new HashMap<String,Object>();
        vars.put("ex", null);
        process(today, vars, PUBLISHED);
        assertEquals(true, evaluate(output.getCondition("5"), vars));
        assertEquals(false, evaluate(fallback.getCondition("5"), vars));
        var names = output.getListJsonValue("output-name", "output-value");
        assertTrue(names.stream().anyMatch(f -> "发布日期".equals(f.get("output-name"))
                && "${rows[i].pubDate}".equals(f.get("output-value"))));
    }

    @Test
    void emptyTodaySelectsLatestPublicationThenQueriesThatActualDate() throws Exception {
        var nodes = nodes();
        var today = nodes.get("5");
        var output = nodes.get("7");
        var fallback = nodes.get("9");
        var dateNode = nodes.get("10");
        var lastDay = nodes.get("11");
        var vars = new HashMap<String,Object>();
        vars.put("ex", null);
        vars.put("quoteDay", "2026/12/31");
        process(today, vars, "{\"count\":0,\"list\":[]}");
        assertEquals(false, evaluate(output.getCondition("5"), vars));
        assertEquals(true, evaluate(fallback.getCondition("5"), vars));
        var lookup = fallback.getListJsonValue("parameter-name","parameter-value");
        assertTrue(lookup.stream().anyMatch(f -> "limit".equals(f.get("parameter-name")) && "1".equals(f.get("parameter-value"))));
        process(fallback, vars, PUBLISHED);
        var expression = dateNode.getListJsonValue("variable-name","variable-value").get(0).get("variable-value");
        Object quoteDay = evaluate(expression, vars);
        assertEquals("2026/12/30", quoteDay);
        vars.put("quoteDay", quoteDay);
        var params = lastDay.getListJsonValue("parameter-name","parameter-value");
        for (String name : new String[]{"pubDateStartTime","pubDateEndTime"}) {
            String value = params.stream().filter(f -> name.equals(f.get("parameter-name"))).findFirst().orElseThrow().get("parameter-value");
            assertEquals("2026/12/30", evaluate(value, vars));
        }
        assertEquals("fail",lastDay.getStringJsonValue("empty-policy"));
        process(lastDay, vars, PUBLISHED);
        assertEquals(true,evaluate(output.getCondition("11"),vars));
        assertEquals(1, ((java.util.List<?>)vars.get("rows")).size());
    }

    @Test
    void missingFallbackDataFailsRatherThanInventingPrices() throws Exception {
        var nodes = nodes();
        var vars = new HashMap<String,Object>();
        vars.put("ex", null);
        process(nodes.get("5"), vars, "{\"count\":0,\"list\":[]}");
        assertThrows(IllegalStateException.class, () -> process(nodes.get("9"), vars, "{\"count\":0,\"list\":[]}"));
        assertThrows(IllegalStateException.class, () -> process(nodes.get("11"), vars, "{\"count\":0,\"list\":[]}"));
        vars.put("ex", new IllegalStateException("HTTP failed"));
        assertEquals(false, evaluate(nodes.get("9").getCondition("5"), vars));
    }
}
