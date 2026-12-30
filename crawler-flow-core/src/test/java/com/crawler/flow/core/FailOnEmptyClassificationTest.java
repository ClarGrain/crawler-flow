package com.crawler.flow.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;

import com.crawler.flow.core.service.FailureClassifier;
import com.crawler.flow.io.CrawlerResponse;
import org.junit.jupiter.api.Test;

/**
 * fail-on-empty 空响应失败的归因与可重试性回归（PR #15 核对）：
 * 200 空正文/空根/空提取字段 -> category=OTHER、detailedCode=parse、不可节点重试；
 * 5xx 空正文（fail-on-http-error 关闭时才走到空检查）仍按状态码可重试。
 */
class FailOnEmptyClassificationTest {

	private static CrawlerResponse resp(int status, String html) {
		return new CrawlerResponse() {
			public int getStatusCode() { return status; }
			public String getHtml() { return html; }
			public Map<String, String> getCookies() { return Map.of(); }
			public Map<String, String> getHeaders() { return Map.of(); }
			public byte[] getBytes() { return new byte[0]; }
			public String getContentType() { return "application/json"; }
		};
	}

	@Test
	void empty200IsParseAndNotRetryable() {
		for (String message : new String[] {
				"JSON API 响应正文为空，HTTP 200",
				"JSON API 响应数据为空",
				"JSON API 提取字段为空，路径=$.list" }) {
			IllegalStateException error = new IllegalStateException(message);
			String category = FailureClassifier.classify(error, 200, "{\"list\":[]}");
			assertEquals(FailureClassifier.OTHER, category, message);
			assertEquals("parse", FailureClassifier.detailedCode(category, error, 200), message);
			assertFalse(Crawler.isRetryable(error, Map.of("resp", resp(200, "{\"list\":[]}"))), message);
		}
	}

	@Test
	void empty5xxStillRetryableByStatus() {
		IllegalStateException error = new IllegalStateException("JSON API 响应正文为空，HTTP 502");
		assertTrue(Crawler.isRetryable(error, Map.of("resp", resp(502, ""))));
	}
}
