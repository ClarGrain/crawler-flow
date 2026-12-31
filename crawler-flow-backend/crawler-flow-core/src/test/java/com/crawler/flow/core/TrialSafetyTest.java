package com.crawler.flow.core;

import com.alibaba.fastjson2.JSONArray;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import com.crawler.flow.ExpressionEngine;
import com.crawler.flow.ExpressionHolder;
import com.crawler.flow.context.CrawlerContext;
import com.crawler.flow.core.executor.function.FileFunctionExecutor;
import com.crawler.flow.core.executor.shape.*;
import com.crawler.flow.core.expression.interpreter.JavaReflection;
import com.crawler.flow.core.io.HttpRequest;
import com.crawler.flow.executor.ShapeExecutor;
import com.crawler.flow.model.CrawlerNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class TrialSafetyTest {
    private static CrawlerContext trial() {
        var ctx = new CrawlerContext();
        ctx.setTrial(true);
        return ctx;
    }

    private static CrawlerNode node(String id, String shape, Map<String,Object> props) {
        CrawlerNode node = new CrawlerNode();
        node.setNodeId(id); node.setNodeName(shape);
        var values = new HashMap<>(props);
        values.put("shape", shape);
        node.setJsonProperty(values);
        return node;
    }

    private static Field field(Class<?> owner, String name) throws Exception {
        Field f = owner.getDeclaredField(name); f.setAccessible(true); return f;
    }

    @Test void trialBudgetCannotBeRaisedByParametersOrLaterNodes() {
        CrawlerContext ctx = trial();
        assertEquals(10,ctx.getRunLimit());
        assertEquals(10,ctx.getMaxRequests());
        assertTrue(ctx.isSuppressCheckpointSave());
        ctx.setRunLimit(100);
        ctx.setMaxRequests(0);
        assertEquals(10,ctx.getRunLimit());
        assertEquals(10,ctx.getMaxRequests());
        ctx.setMaxRequests(2);
        ctx.setMaxRequests(10000);
        assertEquals(2,ctx.getMaxRequests());
        assertEquals(1,ctx.incrementRequestCount());
        assertEquals(2,ctx.incrementRequestCount());
        assertThrows(IllegalStateException.class,ctx::incrementRequestCount);
        var formal = new CrawlerContext();
        formal.setRunLimit(1000);
        formal.setMaxRequests(0);
        assertEquals(1000,formal.getRunLimit());
        assertEquals(0,formal.getMaxRequests());
    }

    @Test void knownExternalWritesFailWithoutCallingEngineOrTransport() {
        ExpressionEngine poison = (e,v) -> { throw new AssertionError("blocked node evaluated a value"); };
        CrawlerContext ctx=trial();
        List<ShapeExecutor> writes=List.of(new WebhookExecutor(poison),new ChannelNotifyExecutor(poison),
                new ExportExecutor(poison),new WorkbookExecutor(poison),new AttachmentExecutor(poison),
                new RequestExecutor(),new JsonApiExecutor(poison,null));
        for (ShapeExecutor executor : writes) {
            var n=node("x",executor.supportShape(),Map.of("method","POST"));
            var e=assertThrows(IllegalArgumentException.class,()->executor.execute(n,ctx,new HashMap<>()));
            assertTrue(e.getMessage().contains("安全试跑"),executor.supportShape());
        }
        var sql=new ExecuteSQLExecutor();
        assertThrows(IllegalArgumentException.class,()->sql.execute(node("sql","executeSql",
                Map.of("datasourceId","unused","sql","delete from demo","statementType","delete")),ctx,new HashMap<>()));
        assertThrows(IllegalArgumentException.class,()->sql.execute(node("sql","executeSql",
                Map.of("datasourceId","unused","sql","select * into outfile '/tmp/demo' from demo","statementType","select")),ctx,new HashMap<>()));
        assertThrows(IllegalArgumentException.class,()->HttpRequest.create().url("https://example.invalid").method("DELETE").execute(ctx));
        assertDoesNotThrow(()->TrialSafety.requireReadMethod("HEAD"));
        assertDoesNotThrow(()->TrialSafety.requireReadMethod("GET"));
    }

    @Test void editorUsesTrialProtectionAndDoesNotDispatchUnknownPlugins() throws Exception {
        AtomicInteger unknownCalls=new AtomicInteger();
        ShapeExecutor unknown=new ShapeExecutor(){
            public String supportShape(){return "unsafe";}
            public void execute(CrawlerNode n,CrawlerContext c,Map<String,Object> v){ unknownCalls.incrementAndGet(); }
        };
        Crawler crawler=new Crawler();
        OutputExecutor output=new OutputExecutor();
        ExpressionEngine expressions=(e,v)->{
            assertTrue(ExpressionHolder.isTrialMode(),"loop and field expressions must be protected");
            return "100".equals(e) ? 100 : "sample";
        };
        field(Crawler.class,"engine").set(crawler,expressions);
        field(OutputExecutor.class,"engine").set(output,expressions);
        Field dispatch=field(Crawler.class,"executorMap");
        Object previous=dispatch.get(null);
        dispatch.set(null,Map.of("start",new StartExecutor(),"output",output,"unsafe",unknown));
        try {
            var root=node("root","start",Map.of());
            var sample=node("rows","output",Map.of("loopCount","100",
                    "output-name",JSONArray.of("field"),"output-value",JSONArray.of("test")));
            root.addNextNode(sample);
            var preview=new CrawlerContext();
            assertEquals(10,crawler.runWithTest(root,preview).size());
            assertTrue(preview.isTrial());
            assertTrue(preview.getErrors().isEmpty());
            assertFalse(ExpressionHolder.isTrialMode(),"trial state must not leak to formal execution");

            root.addNextNode(node("p","unsafe",Map.of()));
            var rejected=new CrawlerContext();
            crawler.runWithTest(root,rejected);
            assertEquals(0,unknownCalls.get());
            assertTrue(rejected.getErrors().stream().anyMatch(e->e.contains("扩展节点")));
        } finally { dispatch.set(null,previous); ExpressionHolder.remove(); }
    }

    @Test void trustedTrialVariableSelectsSampleAndCannotBeForgedInRunOrResume() throws Exception {
        // Real expression parser, not a mock of ternary evaluation.
        var expressions = new com.crawler.flow.core.expression.DefaultExpressionEngine();
        field(expressions.getClass(), "functionExecutors").set(expressions, List.of());
        var crawler = new Crawler();
        var output = new OutputExecutor();
        field(Crawler.class, "engine").set(crawler, expressions);
        field(OutputExecutor.class, "engine").set(output, expressions);
        // Stage the temporary sample in memory, with no DB or external writes.
        var stagedRows = new AtomicInteger();
        field(Crawler.class, "trialResults").set(crawler,
                new com.crawler.flow.core.service.TrialResultService(null, null, null) {
                    @Override public void stage(String id, com.crawler.flow.core.model.CrawlerFlow flow,
                            Map<String,Object> params, List<com.crawler.flow.model.CrawlerOutput> rows) {
                        assertFalse(params.containsKey("__trial"));
                        stagedRows.set(rows.size());
                    }
                });
        Field dispatch = field(Crawler.class, "executorMap");
        Object previous = dispatch.get(null);
        dispatch.set(null, Map.of("start", new StartExecutor(), "output", output));
        try {
            var root = node("root", "start", Map.of());
            root.addNextNode(node("rows", "output", Map.of("loopCount", "${__trial ? 3 : 15}",
                    "output-name", JSONArray.of("trial"), "output-value", JSONArray.of("${__trial}"))));
            var preview = new CrawlerContext();
            var sample = crawler.runWithTest(root, preview);
            assertEquals(3, sample.size());
            assertTrue(sample.stream().allMatch(row -> Boolean.TRUE.equals(row.getValues().get(0))));
            assertTrue(preview.getErrors().isEmpty());
            assertTrue(preview.isTrial());
            assertEquals(10, preview.getMaxRequests());
            assertEquals(10, preview.getRunLimit());

            // Exercise the persisted XML run path too, with immutable forged inputs.
            String xml = """
                    <mxGraphModel><root><mxCell id="0"/><mxCell id="1" parent="0"/>
                    <mxCell id="2" parent="1" vertex="1"><JsonProperty as="data">{"shape":"start"}</JsonProperty></mxCell>
                    <mxCell id="3" parent="1" vertex="1"><JsonProperty as="data">{"shape":"output","loopCount":"${__trial ? 3 : 15}","output-name":["trial"],"output-value":["${__trial}"]}</JsonProperty></mxCell>
                    <mxCell id="4" parent="1" edge="1" source="2" target="3"><JsonProperty as="data">{"condition":""}</JsonProperty></mxCell>
                    </root></mxGraphModel>
                    """;
            var flow = new com.crawler.flow.core.model.CrawlerFlow();
            flow.setId("trial-mode"); flow.setName("mode"); flow.setXml(xml);
            Map<String,Object> forgedTrial = Map.of("__trial", true);
            var formal = crawler.run(flow, forgedTrial);
            assertEquals(15, formal.size());
            assertTrue(formal.stream().allMatch(row -> Boolean.FALSE.equals(row.getValues().get(0))));
            assertEquals(Map.of("__trial", true), forgedTrial);

            Map<String,Object> forgedFormal = Map.of("__trial", false, "__limit", 1000, "__maxRequests", 1000);
            var queuedTrial = crawler.runReserved(flow, forgedFormal,
                    com.crawler.flow.core.model.ExecutionRecord.TRIGGER_TEST, "temporary");
            assertEquals(3, queuedTrial.size());
            assertEquals(3, stagedRows.get());
            assertTrue(queuedTrial.stream().allMatch(row -> Boolean.TRUE.equals(row.getValues().get(0))));
            assertEquals(Map.of("__trial", false, "__limit", 1000, "__maxRequests", 1000), forgedFormal);

            // All resume routes are formal regardless of legacy snapshot contents.
            var checkpoint = new com.crawler.flow.core.model.ExecutionCheckpoint();
            checkpoint.setId("checkpoint");
            checkpoint.setFlowId(flow.getId()); checkpoint.setFlowName(flow.getName());
            checkpoint.setFlowXml(xml); checkpoint.setFailedNodeId("3");
            checkpoint.setVariablesJson("{\"__trial\":true}");
            for (String mode : List.of("restart", "from_failure", "retry_failed_queue")) {
                var resumed = crawler.resumeCheckpoint(checkpoint, mode);
                assertEquals(true, resumed.get("success"), resumed.toString());
                assertEquals(15, resumed.get("outputCount"), mode);
            }
            assertFalse(ExpressionHolder.isTrialMode());
        } finally { dispatch.set(null, previous); ExpressionHolder.remove(); }
    }

    @Test void directFileWriteAndCachedPluginMethodCannotEscapeTrial(@TempDir Path dir) throws Exception {
        Path target=dir.resolve("sub/generated.txt");
        ExpressionHolder.setTrialMode(true);
        try {
            assertThrows(IllegalArgumentException.class,()->FileFunctionExecutor.write(target.toString(),"forbidden",false));
            assertFalse(Files.exists(target));
            var reflection=new JavaReflection();
            var privateHelper=FileFunctionExecutor.class.getDeclaredMethod("getFile",String.class,boolean.class);
            privateHelper.setAccessible(true);
            assertThrows(IllegalArgumentException.class,()->reflection.callMethod(new FileFunctionExecutor(),
                    privateHelper,target.toString(),true));
            assertFalse(Files.exists(target.getParent()));
            // Built-in value methods must remain usable during trial.
            assertEquals("SAMPLE", reflection.callMethod("sample",String.class.getMethod("toUpperCase")));
            var plugin=new Plugin();
            var cached=Plugin.class.getMethod("external");
            assertThrows(IllegalArgumentException.class,()->reflection.callMethod(plugin,cached));
            assertEquals(0,plugin.calls);
        } finally { ExpressionHolder.remove(); }
        FileFunctionExecutor.write(target.toString(),"formal",false);
        assertEquals("formal",Files.readString(target));
    }

    public static class Plugin {
        int calls;
        public void external(){ calls++; }
    }
}
