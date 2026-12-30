package com.crawler.flow.core.io;

import static org.junit.jupiter.api.Assertions.*;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.GZIPOutputStream;

import com.crawler.flow.context.CrawlerContext;
import com.crawler.flow.core.http.HeaderTemplates;
import org.junit.jupiter.api.Test;

class HttpContentEncodingTest {
    private static final byte[] JSON = "{\"title\":\"压缩响应\"}".getBytes(StandardCharsets.UTF_8);

    @Test
    void builtInTemplatesOnlyAdvertiseSupportedEncodings() {
        for (var template : HeaderTemplates.list()) {
            String encoding = template.headers().get("Accept-Encoding");
            if (encoding != null) assertEquals("gzip, deflate", encoding, template.id());
        }
    }

    @Test
    void defaultNegotiationAndExplicitOverrideRemainIntact() throws Exception {
        Method open = HttpRequest.class.getDeclaredMethod("open", String.class, String.class, Map.class);
        open.setAccessible(true);
        HttpURLConnection defaults = (HttpURLConnection) open.invoke(HttpRequest.create(), "http://127.0.0.1/", "GET", Map.of());
        assertEquals("gzip, deflate", defaults.getRequestProperty("Accept-Encoding"));
        HttpURLConnection custom = (HttpURLConnection) open.invoke(HttpRequest.create().header("accept-encoding", "identity"),
                "http://127.0.0.1/", "GET", Map.of());
        assertEquals("identity", custom.getRequestProperty("accept-encoding"));
    }

    @Test
    void plainGzipAndDeflateReturnIdenticalJsonForSuccessAndErrorBodies() throws Exception {
        for (int status : new int[] {200, 400}) {
            assertArrayEquals(JSON, read(new Response(null, JSON), status));
            assertArrayEquals(JSON, read(new Response("identity", JSON), status));
            assertArrayEquals(JSON, read(new Response("GZiP", gzip(JSON)), status));
            assertArrayEquals(JSON, read(new Response("DeFlAtE", deflate(JSON)), status));
        }
    }

    @Test
    void stackedEncodingsAreDecodedInReverseOrder() throws Exception {
        assertArrayEquals(JSON, read(new Response("gzip, deflate", deflate(gzip(JSON))), 200));
        assertArrayEquals(JSON, read(new Response(" Deflate , IDENTITY , GZip ", gzip(deflate(JSON))), 200));
        assertArrayEquals(JSON, read(new Response("gzip, gzip", gzip(gzip(JSON))), 200));
    }

    @Test
    void unsupportedEncodingsFailClearlyAndCloseTheBodyWithoutReturningCompressedBytes() throws Exception {
        for (String encoding : new String[] {"br", "ZsTd", "gzip, br", "br, gzip", "not-gzip"}) {
            Response response = new Response(encoding, JSON);
            IOException error = assertThrows(IOException.class, () -> read(response, 200), encoding);
            assertTrue(error.getMessage().contains("Content-Encoding"), error.getMessage());
            assertTrue(error.getMessage().contains(encoding), error.getMessage());
            assertTrue(response.closed, encoding);
        }
    }

    @Test
    void corruptSupportedEncodingFailsAndClosesTheBody() throws Exception {
        Response response = new Response("gzip", JSON);
        assertThrows(IOException.class, () -> read(response, 200));
        assertTrue(response.closed);
    }

    private static byte[] read(Response response, int status) throws Exception {
        Method read = HttpRequest.class.getDeclaredMethod("readBody", HttpURLConnection.class, int.class, CrawlerContext.class);
        read.setAccessible(true);
        try {
            return (byte[]) read.invoke(HttpRequest.create(), response, status, null);
        } catch (InvocationTargetException e) {
            if (e.getCause() instanceof Exception cause) throw cause;
            throw e;
        }
    }

    private static byte[] gzip(byte[] bytes) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (GZIPOutputStream gzip = new GZIPOutputStream(out)) { gzip.write(bytes); }
        return out.toByteArray();
    }

    private static byte[] deflate(byte[] bytes) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (DeflaterOutputStream deflate = new DeflaterOutputStream(out)) { deflate.write(bytes); }
        return out.toByteArray();
    }

    private static class Response extends HttpURLConnection {
        private final String encoding;
        private final InputStream body;
        private boolean closed;
        Response(String encoding, byte[] bytes) throws Exception {
            super(new URL("http://127.0.0.1/"));
            this.encoding = encoding;
            body = new ByteArrayInputStream(bytes) {
                @Override public void close() throws IOException { closed = true; super.close(); }
            };
        }
        @Override public String getContentEncoding() { return encoding; }
        @Override public InputStream getInputStream() { return body; }
        @Override public InputStream getErrorStream() { return body; }
        @Override public void disconnect() {}
        @Override public boolean usingProxy() { return false; }
        @Override public void connect() {}
    }
}
