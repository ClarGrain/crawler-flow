package org.crawler.flow.core.executor.shape;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.crawler.flow.ExpressionEngine;
import org.crawler.flow.context.CrawlerContext;
import org.crawler.flow.core.Crawler;
import org.crawler.flow.executor.ShapeExecutor;
import org.crawler.flow.model.CrawlerNode;
import org.junit.jupiter.api.Test;

import com.alibaba.fastjson2.JSONArray;

class JsonFailureBranchTest {

    @Test
    void strictMissingFieldDoesNotRunDirectOutput() throws Exception {
        CrawlerNode json = json("missing", "$.doesNotExist", true, null);
        json.addNextNode(output("failed-output", "rows"));

        CrawlerContext context = execute(json);

        assertTrue(context.getOutputs().isEmpty(), "strict extraction failure must not create an empty output row");
        assertEquals(1, context.getErrors().size());
        assertTrue(context.getErrors().get(0).contains("$.doesNotExist"));
    }

    @Test
    void validSiblingSurvivesStrictFailureAndFailedPartialFieldsAreNotOutput() throws Exception {
        CrawlerNode root = node("root", null);
        CrawlerNode failed = json("missing", "$.doesNotExist", true, null);
        // A successful earlier extraction cannot make a failed node's data eligible for normal output.
        failed.setJsonProperty(new HashMap<>(Map.of(
                "shape", "jsonApi", "fail-on-empty", "1",
                "extract-name", JSONArray.of("present", "rows"),
                "extract-path", JSONArray.of("$.list", "$.doesNotExist"))));
        failed.addNextNode(output("failed-output", "present"));
        CrawlerNode valid = json("valid", "$.list", true, null);
        valid.addNextNode(output("valid-output", "rows"));
        root.addNextNode(failed);
        root.addNextNode(valid);

        CrawlerContext context = execute(root);

        assertEquals(1, context.getOutputs().size());
        assertEquals("valid-output", context.getOutputs().get(0).getNodeId());
        assertEquals(List.of(List.of(Map.of("name", "ok"))), context.getOutputs().get(0).getValues());
        assertEquals(1, context.getErrors().size());
        assertTrue(context.getErrors().get(0).contains("$.doesNotExist"));
    }

    @Test
    void explicitErrorBranchCanRecoverAndContinueNormally() throws Exception {
        CrawlerNode json = json("missing", "$.doesNotExist", true, null);
        json.addNextNode(output("normal-output", "rows"));
        CrawlerNode handler = node("handler", "recover");
        handler.setCondition(json.getNodeId(), "${ex != null}");
        handler.addNextNode(output("recovered-output", "rows"));
        json.addNextNode(handler);
        CrawlerNode successOnly = output("success-output", "rows");
        successOnly.setCondition(json.getNodeId(), "${ex == null}");
        json.addNextNode(successOnly);

        CrawlerContext context = execute(json);

        assertEquals(1, context.getOutputs().size());
        assertEquals("recovered-output", context.getOutputs().get(0).getNodeId());
        assertEquals(List.of("recovered"), context.getOutputs().get(0).getValues());
        assertEquals(1, context.getErrors().size());
    }

    @Test
    void skipAndWarnStillAllowConfiguredDownstream() throws Exception {
        for (String policy : List.of("skip", "warn")) {
            CrawlerNode json = json(policy, "$.doesNotExist", true, policy);
            json.addNextNode(output("output", "rows"));

            CrawlerContext context = execute(json);

            assertTrue(context.getErrors().isEmpty(), policy);
            assertEquals(1, context.getOutputs().size(), policy);
            assertEquals(List.of(List.of()), context.getOutputs().get(0).getValues(), policy);
        }
    }

    @Test
    void nonStrictMissingFieldStillLeavesValueEmpty() throws Exception {
        CrawlerNode json = json("loose", "$.doesNotExist", false, null);
        json.addNextNode(output("output", "rows"));

        CrawlerContext context = execute(json);

        assertTrue(context.getErrors().isEmpty());
        assertEquals(1, context.getOutputs().size());
        assertNull(context.getOutputs().get(0).getValues().get(0));
    }

    private CrawlerContext execute(CrawlerNode root) throws Exception {
        ExpressionEngine expressionEngine = (expression, variables) -> switch (expression) {
            case "${ex != null}" -> variables.get("ex") != null;
            case "${ex == null}" -> variables.get("ex") == null;
            default -> variables.get(expression);
        };
        JsonApiExecutor json = new JsonApiExecutor(expressionEngine, null) {
            @Override
            public void execute(CrawlerNode node, CrawlerContext context, Map<String, Object> variables) {
                processBody(node, context, variables, "http://example.invalid/", 200,
                        "{\"list\":[{\"name\":\"ok\"}]}");
            }
        };
        ShapeExecutor recover = new ShapeExecutor() {
            public String supportShape() { return "recover"; }
            public boolean isThread() { return false; }
            public void execute(CrawlerNode node, CrawlerContext context, Map<String, Object> variables) {
                assertTrue(variables.get("ex") instanceof IllegalStateException);
                variables.put("rows", "recovered");
            }
        };
        OutputExecutor output = new OutputExecutor();
        set(output, "engine", expressionEngine);
        Crawler engine = new Crawler();
        set(engine, "engine", expressionEngine);
        set(engine, "executors", List.of(json, output, recover));
        Method init = Crawler.class.getDeclaredMethod("init");
        init.setAccessible(true);
        init.invoke(engine);
        CrawlerContext context = new CrawlerContext();
        context.setRootNode(root);
        engine.execute(2, null, root, context, new HashMap<>());
        return context;
    }

    private static CrawlerNode json(String id, String path, boolean strict, String policy) {
        CrawlerNode node = node(id, "jsonApi");
        Map<String, Object> config = new HashMap<>(Map.of(
                "shape", "jsonApi", "extract-name", JSONArray.of("rows"), "extract-path", JSONArray.of(path)));
        if (strict) config.put("fail-on-empty", "1");
        if (policy != null) config.put("empty-policy", policy);
        node.setJsonProperty(config);
        return node;
    }

    private static CrawlerNode output(String id, String variable) {
        CrawlerNode node = node(id, "output");
        node.setJsonProperty(new HashMap<>(Map.of("shape", "output",
                "output-name", JSONArray.of("value"), "output-value", JSONArray.of(variable))));
        return node;
    }

    private static CrawlerNode node(String id, String shape) {
        CrawlerNode node = new CrawlerNode();
        node.setNodeId(id);
        node.setNodeName(id);
        if (shape != null) node.setJsonProperty(new HashMap<>(Map.of("shape", shape)));
        return node;
    }

    private static void set(Object target, String name, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }
}
