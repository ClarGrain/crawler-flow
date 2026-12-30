package org.crawler.flow.core.executor.shape;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.crawler.flow.ExpressionEngine;
import org.crawler.flow.context.CrawlerContext;
import org.crawler.flow.core.http.UrlGuard;
import org.crawler.flow.model.CrawlerNode;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.alibaba.fastjson2.JSONArray;
import com.sun.net.httpserver.HttpServer;

class JsonApiExecutorTest {

	private static String previousAllowPrivate;

	/** 本类用 127.0.0.1 本地 HttpServer，显式打开 SSRF 护栏的内网放行开关。 */
	@BeforeAll
	static void allowPrivateForLocalServer() {
		previousAllowPrivate = System.getProperty(UrlGuard.ALLOW_PRIVATE_PROPERTY);
		System.setProperty(UrlGuard.ALLOW_PRIVATE_PROPERTY, "true");
	}

	@AfterAll
	static void restoreAllowPrivate() {
		if (previousAllowPrivate == null) {
			System.clearProperty(UrlGuard.ALLOW_PRIVATE_PROPERTY);
		} else {
			System.setProperty(UrlGuard.ALLOW_PRIVATE_PROPERTY, previousAllowPrivate);
		}
	}

	@ParameterizedTest
	@ValueSource(strings = {"", "  \n", "null", "{}", "{\"count\":0}", "{\"list\":null}", "{\"list\":[]}"})
	void rejectsEmptyResponseOrMissingRows(String body) {
		IllegalStateException error = assertThrows(IllegalStateException.class, () -> execute(200, body, true));
		assertTrue(error.getMessage().contains("为空"), error::getMessage);
	}

	@Test
	void keepsHttpErrorWhenGatewayReturnsNoBody() {
		IllegalStateException error = assertThrows(IllegalStateException.class, () -> execute(502, "", true));
		assertTrue(error.getMessage().contains("HTTP 502"));
	}

	@Test
	void allowsEmptyListsByDefaultAndKeepsValidRows() throws IOException {
		assertEquals(List.of(), execute(200, "{\"list\":[]}", false));
		assertEquals(List.of(Map.of("prodName", "大白菜")),
				execute(200, "{\"list\":[{\"prodName\":\"大白菜\"}]}", true));
	}

	/** empty-policy=skip：节假日空 list/空正文/空根/提取缺失均不抛错，rows 置空集合并标记 emptyResult。 */
	@ParameterizedTest
	@ValueSource(strings = {"", "  \n", "null", "{}", "{\"list\":null}", "{\"list\":[]}"})
	void skipPolicyToleratesEmptyAndMarksEmptyResult(String body) throws IOException {
		Map<String, Object> variables = executeVars(200, body, true, "skip");
		assertEquals(List.of(), variables.get("rows"), body);
		assertEquals(Boolean.TRUE, variables.get("emptyResult"), body);
	}

	@Test
	void warnPolicyToleratesEmptyLikeSkip() throws IOException {
		Map<String, Object> variables = executeVars(200, "{\"list\":[]}", true, "warn");
		assertEquals(List.of(), variables.get("rows"));
		assertEquals(Boolean.TRUE, variables.get("emptyResult"));
	}

	@Test
	void skipPolicyKeepsNonEmptyRowsAndDoesNotMark() throws IOException {
		Map<String, Object> variables = executeVars(200,
				"{\"list\":[{\"prodName\":\"大白菜\"}]}", true, "skip");
		assertEquals(List.of(Map.of("prodName", "大白菜")), variables.get("rows"));
		assertEquals(null, variables.get("emptyResult"));
	}

	/** empty-policy 缺失/非法值 = fail，原抛错行为不变；fail-on-empty 未开时 skip 也不生效（不置 emptyResult）。 */
	@Test
	void failPolicyAndFailOnEmptyOffKeepOriginalBehavior() throws IOException {
		assertThrows(IllegalStateException.class,
				() -> executeVars(200, "{\"list\":[]}", true, "fail"));
		assertThrows(IllegalStateException.class,
				() -> executeVars(200, "{\"list\":[]}", true, "bogus"));
		Map<String, Object> variables = executeVars(200, "{\"list\":[]}", false, "skip");
		assertEquals(List.of(), variables.get("rows"));
		assertEquals(null, variables.get("emptyResult"));
	}

	/** 无 HTTP 直测 processBody：skip/warn 空结果不抛错、rows 空集合、emptyResult=true。 */
	@ParameterizedTest
	@ValueSource(strings = {"", "null", "{}", "{\"list\":null}", "{\"list\":[]}"})
	void processBodySkipToleratesEmpty(String body) {
		for (String policy : new String[] {"skip", "warn"}) {
			Map<String, Object> variables = processBody(body, true, policy);
			assertEquals(List.of(), variables.get("rows"), policy + " " + body);
			assertEquals(Boolean.TRUE, variables.get("emptyResult"), policy + " " + body);
		}
	}

	@Test
	void processBodyFailAndOffKeepOriginalBehavior() {
		assertThrows(IllegalStateException.class,
				() -> processBody("{\"list\":[]}", true, "fail"));
		assertThrows(IllegalStateException.class,
				() -> processBody("", true, null));
		Map<String, Object> variables = processBody("{\"list\":[]}", false, "skip");
		assertEquals(List.of(), variables.get("rows"));
		assertEquals(null, variables.get("emptyResult"));
		Map<String, Object> ok = processBody("{\"list\":[{\"prodName\":\"大白菜\"}]}", true, "skip");
		assertEquals(List.of(Map.of("prodName", "大白菜")), ok.get("rows"));
		assertEquals(null, ok.get("emptyResult"));
	}

	private Map<String, Object> processBody(String body, boolean failOnEmpty, String emptyPolicy) {
		CrawlerNode node = new CrawlerNode();
		Map<String, Object> config = new HashMap<>();
		config.put("extract-name", JSONArray.of("rows"));
		config.put("extract-path", JSONArray.of("$.list"));
		if (failOnEmpty) {
			config.put("fail-on-empty", "1");
		}
		if (emptyPolicy != null) {
			config.put("empty-policy", emptyPolicy);
		}
		node.setJsonProperty(config);
		Map<String, Object> variables = new HashMap<>();
		JsonApiExecutor.processBody(node, new CrawlerContext(), variables,
				"http://example.invalid/", 200, body);
		return variables;
	}

	@Test
	void emptyPolicyNormalization() {
		assertEquals("skip", JsonApiExecutor.emptyPolicy(" SKIP "));
		assertEquals("warn", JsonApiExecutor.emptyPolicy("Warn"));
		assertEquals("fail", JsonApiExecutor.emptyPolicy(null));
		assertEquals("fail", JsonApiExecutor.emptyPolicy(""));
		assertEquals("skip", JsonApiExecutor.emptyPolicy("ignore"));
		assertTrue(JsonApiExecutor.isEmptyPolicySkip("skip"));
	}

	private Object execute(int status, String body, boolean failOnEmpty) throws IOException {
		return executeVars(status, body, failOnEmpty, null).get("rows");
	}

	private Map<String, Object> executeVars(int status, String body, boolean failOnEmpty,
			String emptyPolicy) throws IOException {
		HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.createContext("/", exchange -> {
			try (exchange) {
				byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
				exchange.sendResponseHeaders(status, bytes.length);
				exchange.getResponseBody().write(bytes);
			}
		});
		server.start();
		try {
			CrawlerNode node = new CrawlerNode();
			Map<String, Object> config = new HashMap<>();
			config.put("url", "http://127.0.0.1:" + server.getAddress().getPort() + "/");
			config.put("proxy", "direct");
			config.put("extract-name", JSONArray.of("rows"));
			config.put("extract-path", JSONArray.of("$.list"));
			if (failOnEmpty) {
				config.put("fail-on-empty", "1");
			}
			if (emptyPolicy != null) {
				config.put("empty-policy", emptyPolicy);
			}
			node.setJsonProperty(config);
			ExpressionEngine engine = (expression, variables) -> expression;
			JsonApiExecutor executor = new JsonApiExecutor(engine, new HttpNodeSupport(engine, null));
			Map<String, Object> variables = new HashMap<>();
			executor.execute(node, new CrawlerContext(), variables);
			return variables;
		} finally {
			server.stop(0);
		}
	}
}
