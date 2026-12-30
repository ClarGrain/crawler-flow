package com.crawler.flow.core.ai;

import static org.junit.jupiter.api.Assertions.*;

import java.io.StringReader;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import javax.xml.parsers.DocumentBuilderFactory;

import org.junit.jupiter.api.Test;
import org.xml.sax.InputSource;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;

class AiFlowRowsTest {
    @Test void generatedColumnExpressionsBuildCompleteRows() throws Exception {
        var plan = AiService.planFromLlmJson(JSON.parseObject("""
                {"url":"https://example.com","export":true,"fields":[
                 {"key":"titles","selector":".title","type":"text"},
                 {"key":"links","selector":"a","type":"attr","attr":"href"}]}
                """), "采集全部标题和链接");
        var generated = properties(AiService.buildFlowResult(plan, "llm"));
        var node = shape(generated, "variable");
        var engine = new com.crawler.flow.core.expression.DefaultExpressionEngine();
        var field = engine.getClass().getDeclaredField("functionExecutors");
        field.setAccessible(true);
        field.set(engine, List.of(new com.crawler.flow.core.executor.function.ListFunctionExecutor(),
            new com.crawler.flow.core.executor.function.ExtractFunctionExecutor()));
        var variables = new java.util.HashMap<String, Object>();
        variables.put("resp", Map.of("html", "<a class='title' href='/a'>same</a>".repeat(65)));
        var names = node.getJSONArray("variable-name");
        var values = node.getJSONArray("variable-value");
        for (int i = 0; i < names.size(); i++)
            variables.put(names.getString(i), engine.execute(values.getString(i), variables));
        assertEquals(65, ((List<?>) variables.get("rows")).size());
        variables.put("i", 64);
        assertEquals("same", engine.execute(shape(generated, "output").getJSONArray("output-value").getString(0), variables));
        assertEquals("${rows}", shape(generated, "export").getString("export-source"));
    }

    @Test void dynamicPagesRequirePlaywrightJavascript() throws Exception {
        var render = shape(properties(AiService.generateFlowLocal("抓取 https://example.com JS 动态页面标题")), "render");
        assertEquals("playwright", render.getString("render-driver"));
        assertEquals("1", render.getString("render-require-js"));
    }

    @Test void inventedLlmLimitIsIgnored() {
        var plan = AiService.planFromLlmJson(JSON.parseObject("""
                {"url":"https://example.com","rowLimit":50,"fields":[
                  {"key":"titles","selector":"a","type":"text"}]}
                """), "采集所有标题");
        assertEquals(0, plan.rowLimit);
        assertEquals(75, AiService.explicitRowLimit("最多 75 行"));
        assertEquals(0, AiService.explicitRowLimit("至少 50 条，翻 10 页"));
    }

    @Test void incompatibleColumnsFailClearlyBeforeLimiting() {
        var error = assertThrows(IllegalArgumentException.class, () ->
            com.crawler.flow.core.executor.function.ListFunctionExecutor.rows(
                List.of("names", "prices"), List.of(List.of("a", "b"), List.of("10")), 1));
        assertTrue(error.getMessage().contains("数量不一致"));
    }

    @Test void alignedRowsRetainDuplicatesEmptyFieldsAndAllRecords() {
        var names = new ArrayList<String>();
        var prices = new ArrayList<String>();
        for (int i = 0; i < 65; i++) { names.add("same"); prices.add(i == 2 ? "" : "10"); }
        var rows = com.crawler.flow.core.executor.function.ListFunctionExecutor.rows(
            List.of("names", "prices"), List.of(names, prices), 0);
        assertEquals(65, rows.size());
        assertEquals("", rows.get(2).get("prices"));
        assertEquals(7, com.crawler.flow.core.executor.function.ListFunctionExecutor.rows(
            List.of("names", "prices"), List.of(names, prices), 7).size());
    }

    static List<JSONObject> properties(Map<String, Object> result) throws Exception {
        var document = DocumentBuilderFactory.newInstance().newDocumentBuilder()
                .parse(new InputSource(new StringReader((String) result.get("xml"))));
        var elements = document.getElementsByTagName("JsonProperty");
        List<JSONObject> properties = new ArrayList<>();
        for (int i = 0; i < elements.getLength(); i++) {
            properties.add(JSON.parseObject(elements.item(i).getTextContent()));
        }
        return properties;
    }

    static JSONObject shape(List<JSONObject> properties, String shape) {
        return properties.stream().filter(p -> shape.equals(p.getString("shape"))).findFirst().orElseThrow();
    }

    @Test void defaultHasNoLossyFirstColumnCleaning() throws Exception {
        var result = AiService.generateFlowLocal("抓取 https://example.com 商品名称、价格和链接，导出 CSV");
        var properties = properties(result);
        assertTrue(properties.stream().noneMatch(p -> "transform".equals(p.getString("shape"))));
        JSONObject output = shape(properties, "output");
        assertEquals("${list.length(rows)}", output.getString("loopCount"));
        assertEquals("${rows[i]['names']}", output.getJSONArray("output-value").getString(0));
        assertFalse(result.get("explanation").toString().contains("清洗去重"));
    }

    @Test void rowContainerProducesRelativeFieldsAndWholeRows() throws Exception {
        var plan = AiService.planFromLlmJson(JSON.parseObject("""
                {"url":"https://example.com", "rowSelector":".item", "rowLimit":0,
                 "export":true,"webhook":true,"fields":[
                 {"key":"names","label":"名称","selector":".name","type":"text"},
                 {"key":"links","label":"链接","selector":"a","type":"attr","attr":"href"},
                 {"key":"html","label":"HTML","selector":".detail","type":"outerhtml"}]}
                """), "采集所有行");
        var properties = properties(AiService.buildFlowResult(plan, "llm"));
        var row = shape(properties, "rowExtract");
        assertEquals(".item", row.getString("row-selector"));
        assertEquals("rows", row.getString("row-target"));
        assertEquals("0", row.getString("row-limit"));
        assertInstanceOf(String.class, row.get("row-fields"));
        JSONArray fields = JSON.parseArray(row.getString("row-fields"));
        assertEquals("names", fields.getJSONObject(0).getString("name"));
        assertEquals("href", fields.getJSONObject(1).getString("attr"));
        assertEquals("outerhtml", fields.getJSONObject(2).getString("type"));
        var output = shape(properties, "output");
        assertEquals("${list.length(rows)}", output.getString("loopCount"));
        assertEquals("${rows[i]['names']}", output.getJSONArray("output-value").getString(0));
        assertEquals("${rows}", shape(properties, "export").getString("export-source"));
        assertTrue(shape(properties, "webhook").getString("webhook-body").contains("${json.stringify(rows)}"));
    }

    @Test void localExplicitContainerAndLimitAreSupported() throws Exception {
        var properties = properties(AiService.generateFlowLocal(
                "抓取 https://example.com 商品名称和价格，行选择器 `.item`，最多 75 行"));
        assertEquals("75", shape(properties, "rowExtract").getString("row-limit"));
    }

    @Test void legacyLlmWithoutContainerKeepsUnfilteredColumns() throws Exception {
        var plan = AiService.planFromLlmJson(JSON.parseObject("""
                {"url":"https://example.com","fields":[
                 {"key":"titles","label":"标题","selector":"a","type":"text"}]}
                """), "采集标题");
        var properties = properties(AiService.buildFlowResult(plan, "llm"));
        assertNotNull(shape(properties, "variable"));
        assertEquals("${list.length(rows)}", shape(properties, "output").getString("loopCount"));
    }

    @Test void explicitLimitWithoutContainerLimitsOutputRows() throws Exception {
        var properties = properties(AiService.generateFlowLocal(
                "抓取 https://example.com 标题和链接，最多 7 条"));
        assertEquals("${list.length(rows)}",
                shape(properties, "output").getString("loopCount"));
        assertTrue(shape(properties, "variable").getJSONArray("variable-value").toString().contains("],7)"));
        assertTrue(properties.stream().noneMatch(p -> "transform".equals(p.getString("shape"))));
    }
}
