package org.crawler.flow.core;

import com.alibaba.fastjson2.JSONArray;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.crawler.flow.ExpressionEngine;
import org.crawler.flow.ExpressionHolder;
import org.crawler.flow.context.CrawlerContext;
import org.crawler.flow.core.executor.function.FileFunctionExecutor;
import org.crawler.flow.core.executor.shape.*;
import org.crawler.flow.core.expression.interpreter.JavaReflection;
import org.crawler.flow.core.io.HttpRequest;
import org.crawler.flow.executor.ShapeExecutor;
import org.crawler.flow.model.CrawlerNode;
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
