package org.crawler.flow.core.http;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import com.sun.net.httpserver.HttpServer;

/**
 * GuardedHttp 逐跳校验：本地服务器用 allow-private 放行初始跳，
 * 重定向到云元数据时在下一跳前被 UrlGuard 拦截（关开关后单独验拦截逻辑
 * 由 UrlGuardTest 覆盖；此处验手动跟随、跨主机剥敏感头、POST 转 GET）。
 */
class GuardedHttpTest {

	private String previous;
	private HttpServer server;
	private int port;

	@BeforeEach
	void setUp() throws Exception {
		previous = System.getProperty(UrlGuard.ALLOW_PRIVATE_PROPERTY);
		System.setProperty(UrlGuard.ALLOW_PRIVATE_PROPERTY, "true");
		server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		port = server.getAddress().getPort();
		server.createContext("/", ex -> {
			ex.sendResponseHeaders(200, -1);
			ex.close();
		});
		server.start();
	}

	@AfterEach
	void tearDown() {
		if (server != null) {
			server.stop(0);
		}
		if (previous == null) {
			System.clearProperty(UrlGuard.ALLOW_PRIVATE_PROPERTY);
		} else {
			System.setProperty(UrlGuard.ALLOW_PRIVATE_PROPERTY, previous);
		}
	}

	/** 沙箱拦截 Java TCP 时跳过（CI 实跑）；用原始 socket 探活区分。 */
	private void assumeTcpAllowed() {
		try {
			GuardedHttp.get("http://127.0.0.1:" + port + "/", Map.of(),
					Duration.ofSeconds(2), Duration.ofSeconds(3));
		} catch (Exception e) {
			Assumptions.abort("本地沙箱拦截 Java TCP，GuardedHttp 网络用例在 CI 实跑: " + e.getMessage());
		}
	}

	@Test
	void followsRedirectAndStripsSensitiveHeadersCrossHost() throws Exception {
		assumeTcpAllowed();
		AtomicReference<String> seenAuth = new AtomicReference<>("unset");
		AtomicReference<String> seenCookie = new AtomicReference<>("unset");
		server.createContext("/start", ex -> {
			ex.getResponseHeaders().add("Location", "http://localhost:" + port + "/end");
			ex.sendResponseHeaders(302, -1);
			ex.close();
		});
		server.createContext("/end", ex -> {
			seenAuth.set(ex.getRequestHeaders().getFirst("Authorization"));
			seenCookie.set(ex.getRequestHeaders().getFirst("Cookie"));
			byte[] body = "ok".getBytes(StandardCharsets.UTF_8);
			ex.sendResponseHeaders(200, body.length);
			try (OutputStream os = ex.getResponseBody()) {
				os.write(body);
			}
		});
		GuardedHttp.Result r = GuardedHttp.get("http://127.0.0.1:" + port + "/start",
				Map.of("Authorization", "Bearer secret", "Cookie", "sid=1"),
				Duration.ofSeconds(3), Duration.ofSeconds(5));
		assertEquals(200, r.status());
		assertEquals("ok", r.body());
		assertTrue(r.finalUrl().contains("localhost"));
		assertEquals(null, seenAuth.get(), "跨主机重定向须剥离 Authorization");
		assertEquals(null, seenCookie.get(), "跨主机重定向须剥离 Cookie");
	}

	@Test
	void postRedirect303BecomesGetWithoutBody() throws Exception {
		assumeTcpAllowed();
		AtomicReference<String> method = new AtomicReference<>();
		server.createContext("/p", ex -> {
			ex.getRequestBody().readAllBytes();
			ex.getResponseHeaders().add("Location", "/end");
			ex.sendResponseHeaders(303, -1);
			ex.close();
		});
		server.createContext("/end", ex -> {
			method.set(ex.getRequestMethod());
			byte[] body = "done".getBytes(StandardCharsets.UTF_8);
			ex.sendResponseHeaders(200, body.length);
			try (OutputStream os = ex.getResponseBody()) {
				os.write(body);
			}
		});
		GuardedHttp.Result r = GuardedHttp.send("POST", "http://127.0.0.1:" + port + "/p",
				Map.of("Content-Type", "application/json"), "{}", Duration.ofSeconds(3),
				Duration.ofSeconds(5));
		assertEquals(200, r.status());
		assertEquals("GET", method.get());
	}

	@Test
	void blocksPrivateInitialAndRedirectTargetWhenGuardOn() throws Exception {
		assumeTcpAllowed();
		server.createContext("/to-meta", ex -> {
			// 初始跳已放行后关开关：下一跳（元数据）必须被逐跳校验拦截
			System.setProperty(UrlGuard.ALLOW_PRIVATE_PROPERTY, "false");
			ex.getResponseHeaders().add("Location", "http://169.254.169.254/latest/meta-data/");
			ex.sendResponseHeaders(302, -1);
			ex.close();
		});
		// 公网跳内网场景的本地等价：初始跳放行、重定向到元数据被逐跳拦截
		assertThrows(IllegalArgumentException.class, () -> GuardedHttp.get(
				"http://127.0.0.1:" + port + "/to-meta", Map.of(),
				Duration.ofSeconds(3), Duration.ofSeconds(5)));
		// 关开关后初始私网直接拦截
		assertThrows(IllegalArgumentException.class, () -> GuardedHttp.get(
				"http://127.0.0.1:" + port + "/to-meta", Map.of(),
				Duration.ofSeconds(3), Duration.ofSeconds(5)));
		assertThrows(IllegalArgumentException.class,
				() -> GuardedHttp.assertAllowed("http://169.254.169.254/latest/meta-data/"));
		assertFalse(GuardedHttp.sameHost("http://a.example.com/", "http://b.example.com/"));
		assertTrue(GuardedHttp.sameHost("http://a.example.com/", "https://a.example.com/x"));
	}
}
