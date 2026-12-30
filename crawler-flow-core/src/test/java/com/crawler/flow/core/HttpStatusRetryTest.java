package com.crawler.flow.core;

import com.crawler.flow.context.CrawlerContext;
import com.crawler.flow.core.io.HttpRequest;
import com.crawler.flow.core.io.HttpResponse;
import com.crawler.flow.executor.ShapeExecutor;
import com.crawler.flow.model.CrawlerNode;
import org.junit.jupiter.api.Test;

import java.io.*;
import java.lang.reflect.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class HttpStatusRetryTest {
    /** A JDK HTTP error with no body has no error stream; getInputStream throws. */
    private static HttpURLConnection connection(int status, String body) throws Exception {
        return new HttpURLConnection(new URL("https://example.invalid/")) {
            public void connect() {}
            public boolean usingProxy() { return false; }
            public void disconnect() {}
            public InputStream getErrorStream() {
                return status < 400 || body.isEmpty() ? null : new ByteArrayInputStream(body.getBytes(StandardCharsets.UTF_8));
            }
            public InputStream getInputStream() throws IOException {
                if (status >= 400) throw new IOException("Server returned HTTP response code: " + status);
                return new ByteArrayInputStream(body.getBytes(StandardCharsets.UTF_8));
            }
        };
    }

    private static int attempts(int status, String body) throws Exception {
        return attempts(status,body,"GET",false);
    }

    private static int attempts(int status, String body, String method, boolean idempotent) throws Exception {
        var read = HttpRequest.class.getDeclaredMethod("readBody", HttpURLConnection.class, int.class, CrawlerContext.class);
        read.setAccessible(true);
        var retry = Crawler.class.getDeclaredMethod("executeWithRetry", ShapeExecutor.class, CrawlerNode.class, CrawlerContext.class, Map.class);
        retry.setAccessible(true);
        var node = new CrawlerNode();
        node.setJsonProperty(Map.of("retry-count","1","retry-interval-ms","0", "method",method, "retry-idempotent",idempotent?"1":"0"));
        var count = new AtomicInteger();
        Map<String,Object> variables = new HashMap<>();
        ShapeExecutor executor = new ShapeExecutor() {
            public String supportShape() { return "jsonApi"; }
            public void execute(CrawlerNode n, CrawlerContext ctx, Map<String,Object> vars) {
                count.incrementAndGet();
                try {
                    byte[] bytes = (byte[]) read.invoke(HttpRequest.create(), connection(status,body), status, ctx);
                    vars.put("resp", new HttpResponse(status,Map.of(),Map.of(),bytes,"application/json",null,"UTF-8"));
                } catch (Exception e) { throw new IllegalStateException("JSON API 请求失败", e); }
                throw new IllegalStateException(status >= 400 ? "HTTP "+status : "JSON 解析失败");
            }
        };
        var failure = assertThrows(InvocationTargetException.class,
                () -> retry.invoke(new Crawler(),executor,node,new CrawlerContext(),variables));
        assertInstanceOf(IllegalStateException.class,failure.getCause());
        var response = assertInstanceOf(HttpResponse.class,variables.get("resp"));
        assertEquals(body,response.getHtml());
        return count.get();
    }

    @Test void retryableErrorWithOrWithoutBodyRetainsItsStatus() throws Exception {
        assertEquals(2,attempts(503,""));
        assertEquals(2,attempts(503,"maintenance"));
        assertEquals(2,attempts(408,""));
        assertEquals(2,attempts(429,""));
    }

    @Test void writeRequestsAreNotRepeatedUnlessExplicitlyCertifiedIdempotent() throws Exception {
        assertEquals(1,attempts(503,"","POST",false));
        assertEquals(1,attempts(429,"","DELETE",false));
        assertEquals(2,attempts(503,"","POST",true));
    }

    @Test void ordinaryClientErrorsAndParsingFailuresAreNotRetried() throws Exception {
        assertEquals(1,attempts(400,"bad request"));
        assertEquals(1,attempts(403,"Forbidden"));
        assertEquals(1,attempts(404,""));
        assertEquals(1,attempts(200,"invalid JSON"));
    }
    @Test void staleUpstreamStatusDoesNotControlTheNextRequest() throws Exception {
        var retry = Crawler.class.getDeclaredMethod("executeWithRetry", ShapeExecutor.class, CrawlerNode.class, CrawlerContext.class, Map.class);
        retry.setAccessible(true);
        var node = new CrawlerNode();
        node.setJsonProperty(Map.of("retry-count","1","retry-interval-ms","0"));
        for (int status : new int[] {403, 503}) {
            var count = new AtomicInteger();
            Map<String,Object> variables = new HashMap<>();
            var upstream = new HttpResponse(status, Map.of(), Map.of(), new byte[0], null, null, null);
            variables.put("resp", upstream);
            ShapeExecutor executor = new ShapeExecutor() {
                public String supportShape() { return "jsonApi"; }
                public void execute(CrawlerNode n, CrawlerContext ctx, Map<String,Object> vars) {
                    assertSame(upstream, vars.get("resp"));
                    count.incrementAndGet();
                    if (status == 403) throw new IllegalStateException("timeout",new SocketTimeoutException());
                    throw new IllegalArgumentException("配置不合法");
                }
            };
            var failure = assertThrows(InvocationTargetException.class,
                    () -> retry.invoke(new Crawler(), executor, node, new CrawlerContext(), variables));
            assertInstanceOf(RuntimeException.class,failure.getCause());
            assertEquals(status == 403 ? 2 : 1, count.get());
        }
    }

}
