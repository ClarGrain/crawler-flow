package org.crawler.flow.core.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.net.InetSocketAddress;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Base64;
import java.util.concurrent.atomic.AtomicReference;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import com.sun.net.httpserver.HttpServer;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 平台后端测试：无 H2 依赖，用内存假 JdbcTemplate（只解析本服务用到的
 * insert/update/delete/select/count 形态）验证租户/市场/Worker/推送/血缘/
 * 质量评分/审计导出的业务逻辑；纯逻辑（评分、CSV 转义、心跳状态）单独测。
 */
class PlatformServiceTest {

	@Test
	void tenantSeedAndMarketFlow() {
		PlatformService svc = new PlatformService(new FakeJdbc());
		svc.ensureDefaultTenant();
		svc.ensureDefaultTenant();
		assertEquals(1, svc.listTenants().size());
		assertEquals("default", svc.listTenants().get(0).get("code"));

		Map<String, Object> tenant = svc.createTenant("acme-1", "Acme 租户");
		assertEquals("acme-1", tenant.get("code"));
		assertThrows(IllegalArgumentException.class, () -> svc.createTenant("acme-1", "重复"));
		assertThrows(IllegalArgumentException.class, () -> svc.createTenant("x", "太短"));
		assertThrows(IllegalArgumentException.class, () -> svc.createTenant("bad code!", "非法"));
		assertThrows(IllegalArgumentException.class, () -> svc.createTenant("ok-code", " "));
		assertTrue(PlatformService.isValidTenantCode("default"));
		assertFalse(PlatformService.isValidTenantCode("-abc"));

		// 种子幂等：3 flow + 2 plugin，重复调用不增
		svc.ensureSeedMarket();
		svc.ensureSeedMarket();
		assertEquals(5, svc.marketList(null, null).size());
		assertEquals(3, svc.marketList("flow", null).size());
		assertEquals(2, svc.marketList("plugin", null).size());
		assertEquals(1, svc.marketList(null, "去重").size());
		assertThrows(IllegalArgumentException.class, () -> svc.marketList("theme", null));

		Map<String, Object> published = svc.marketPublish(Map.of(
				"type", "flow", "name", "我的模板", "description", "desc",
				"tags", List.of("a", "b"), "content", "{\"kind\":\"flow-template\"}"),
				"acme-1", "alice");
		String id = String.valueOf(published.get("id"));
		assertEquals("acme-1", published.get("tenantId"));
		assertEquals(1, svc.marketList("flow", "我的模板").size());
		assertThrows(IllegalArgumentException.class,
				() -> svc.marketPublish(Map.of("type", "flow", "name", "无内容"), "default", "alice"));

		Map<String, Object> installed = svc.marketInstall(id);
		assertEquals("{\"kind\":\"flow-template\"}", installed.get("content"));
		assertEquals(1, installed.get("downloads"));
		assertEquals(2, svc.marketInstall(id).get("downloads"));
		assertThrows(IllegalArgumentException.class, () -> svc.marketInstall("missing"));

		svc.marketDelete(id);
		assertEquals(0, svc.marketList("flow", "我的模板").size());
		assertThrows(IllegalArgumentException.class, () -> svc.marketDelete(id));
	}

	@Test
	void workerRegisterHeartbeatAndOffline() {
		FakeJdbc fake = new FakeJdbc();
		fake.addRow("sp_flow", Map.of("id", "flow-1", "tenant_id", "default"));
		PlatformService svc = new PlatformService(fake);
		Map<String, Object> w1 = svc.workerRegister("node-a", "http://127.0.0.1:9001", "crawl", "default");
		Map<String, Object> w2 = svc.workerRegister("node-b", "http://127.0.0.1:9002", "crawl,render", "default");
		// 同名重复注册复用 id
		assertEquals(w1.get("id"),
				svc.workerRegister("node-a", "http://127.0.0.1:9001", "crawl", "default").get("id"));
		assertThrows(IllegalArgumentException.class,
				() -> svc.workerRegister("bad", "ftp://x", "", "default"));

		svc.workerHeartbeat(String.valueOf(w1.get("id")), 80);
		svc.workerHeartbeat(String.valueOf(w2.get("id")), 20);
		assertThrows(IllegalArgumentException.class, () -> svc.workerHeartbeat("missing", 1));

		List<Map<String, Object>> workers = svc.workerList();
		assertEquals(2, workers.size());
		assertTrue(workers.stream().allMatch(w -> "ONLINE".equals(w.get("status"))));

		// 节点注册与心跳仅供观察，不能伪造派发记录或用量。
		assertTrue(svc.lineageList("flow-1", 10).isEmpty());
		assertTrue(svc.usageList(null).isEmpty());

		// 心跳过期（>90s）查询时标 OFFLINE；全部离线时派发返回 null
		for (Map<String, Object> row : fake.rows("sp_worker_node")) {
			row.put("last_heartbeat", new Timestamp(System.currentTimeMillis() - 120_000));
		}
		assertTrue(svc.workerList().stream().allMatch(w -> "OFFLINE".equals(w.get("status"))));

		long now = 1_000_000L;
		assertEquals("ONLINE", PlatformService.workerStatus(now - 90_000, now));
		assertEquals("OFFLINE", PlatformService.workerStatus(now - 90_001, now));
		assertEquals("OFFLINE", PlatformService.workerStatus(null, now));
	}

	@Test
	void pushRegisterListAndDispatchFailureDoesNotThrow() {
		PlatformService svc = new PlatformService(new FakeJdbc());
		Map<String, Object> device = svc.pushRegister("alice", "web", "http://127.0.0.1:9/push");
		// 同用户同 endpoint 重复注册复用 id
		assertEquals(device.get("id"),
				svc.pushRegister("alice", "android", "http://127.0.0.1:9/push").get("id"));
		assertEquals(1, svc.pushList("alice").size());
		assertEquals(0, svc.pushList("bob").size());
		assertThrows(IllegalArgumentException.class, () -> svc.pushList(""));
		assertThrows(IllegalArgumentException.class,
				() -> svc.pushRegister("alice", "web", "not-a-url"));

		List<Map<String, Object>> results = svc.pushDispatch("标题", "正文", "default", "alice");
		assertEquals(1, results.size());
		assertEquals(Boolean.FALSE, results.get(0).get("ok"));
		assertNotNull(results.get(0).get("error"));
	}

	@Test
	void lineageAndAuditCsvEscapeFormulaInjection() {
		FakeJdbc fake = new FakeJdbc();
		PlatformService svc = new PlatformService(fake);
		svc.lineageRecord("exec-1", "flow-1", "node-1", "OUTPUT", "=SUM(A1:A2),evil");
		svc.lineageRecord("exec-1", "flow-1", null, "START", "开始 \"quoted\"");
		assertEquals(2, svc.lineageList("flow-1", 10).size());
		assertEquals(0, svc.lineageList("other-flow", 10).size());

		String lineageCsv = svc.lineageExportCsv("flow-1");
		assertTrue(lineageCsv.startsWith("id,executionId,flowId,nodeId,eventType,detail,createDate\r\n"));
		assertTrue(lineageCsv.contains("\"'=SUM(A1:A2),evil\""), lineageCsv);
		assertTrue(lineageCsv.contains("\"开始 \"\"quoted\"\"\""), lineageCsv);

		fake.addRow("sp_audit_log", Map.of("id", "a1", "username", "alice", "action", "登录",
				"target", "@cmd", "detail", "+2+2", "ip", "127.0.0.1",
				"create_date", new Timestamp(System.currentTimeMillis())));
		fake.addRow("sp_audit_log", Map.of("id", "a2", "username", "bob", "action", "保存",
				"target", "flow-1", "detail", "ok", "ip", "127.0.0.1",
				"create_date", new Timestamp(System.currentTimeMillis())));
		String auditCsv = svc.auditExportCsv(null);
		assertTrue(auditCsv.contains("'@cmd"), auditCsv);
		assertTrue(auditCsv.contains("'+2+2"), auditCsv);
		assertTrue(svc.auditExportCsv("alice").contains("alice"));
		assertFalse(svc.auditExportCsv("alice").contains("bob"));

		assertEquals("'=2+2", PlatformService.csvCell("=2+2"));
		assertEquals("\"a,b\"", PlatformService.csvCell("a,b"));
		assertEquals("", PlatformService.csvCell(null));
	}

	@Test
	void qualityScoreFromRecordAndPureLogic() {
		FakeJdbc fake = new FakeJdbc();
		PlatformService svc = new PlatformService(fake);
		assertThrows(IllegalArgumentException.class, () -> svc.qualityScore("missing"));

		fake.addRow("sp_execution_record", Map.of(
				"id", "exec-good", "flow_id", "flow-1", "flow_name", "好流程",
				"status", "SUCCESS", "output_count", 100,
				"quality_json", "{\"rowCount\":100,\"fieldCount\":2,\"duplicateRate\":0,"
						+ "\"fields\":[{\"name\":\"title\",\"emptyRate\":0},"
						+ "{\"name\":\"url\",\"emptyRate\":0.1}]}"));
		Map<String, Object> good = svc.qualityScore("exec-good");
		assertEquals(98, good.get("score")); // 平均空值率 0.05 -> 扣 2（四舍五入 1.5->2）
		assertEquals("A", good.get("grade"));
		assertEquals("exec-good", good.get("executionId"));

		fake.addRow("sp_execution_record", Map.of(
				"id", "exec-bad", "flow_id", "flow-1", "flow_name", "坏流程",
				"status", "FAILED", "output_count", 0, "failure_category", "SELECTOR_BROKEN",
				"quality_json", "{\"rowCount\":0,\"fieldCount\":1,\"duplicateRate\":0.5,"
						+ "\"fields\":[{\"name\":\"title\",\"emptyRate\":1}]}"));
		Map<String, Object> bad = svc.qualityScore("exec-bad");
		assertEquals(0, bad.get("score")); // 100-40失败-30零行-30空值-10重复 -> 下限 0
		assertEquals("E", bad.get("grade"));
		String suggestions = String.valueOf(bad.get("suggestions"));
		assertTrue(suggestions.contains("选择器"), suggestions);
		assertTrue(suggestions.contains("0 行"), suggestions);
		assertTrue(suggestions.contains("空值率过高"), suggestions);
		assertTrue(suggestions.contains("重复率偏高"), suggestions);

		// 无质量报告 + 成功但有产出：只扣无报告 10 分
		Map<String, Object> noReport = PlatformService.scoreQuality("SUCCESS", null, 10, null);
		assertEquals(90, noReport.get("score"));
		// 失败分类建议
		assertTrue(String.valueOf(PlatformService.scoreQuality("FAILED", "LOGIN_EXPIRED", 5, null)
				.get("suggestions")).contains("登录失效"));
		assertTrue(String.valueOf(PlatformService.scoreQuality("FAILED", "BLOCKED_RATE_LIMIT", 5, null)
				.get("suggestions")).contains("限流"));
		assertTrue(String.valueOf(PlatformService.scoreQuality("FAILED", "NETWORK", 5, null)
				.get("suggestions")).contains("网络"));
	}

	@Test
	void usageRecordingCostEstimateAndQuota() {
		FakeJdbc fake = new FakeJdbc();
		fake.addRow("sp_flow", Map.of("id", "flow-1", "tenant_id", "acme"));
		PlatformService svc = new PlatformService(fake);
		svc.ensureDefaultTenant();
		svc.createTenant("acme", "Acme");

		// 当月 upsert 累计：执行 2 + AI 3 + 推送 10 + 派发 1
		svc.recordUsage("acme", "executions");
		svc.recordUsage("acme", "executions");
		svc.recordUsage("acme", "ai_calls");
		svc.recordUsage("acme", "ai_calls");
		svc.recordUsage("acme", "ai_calls");
		for (int i = 0; i < 10; i++) {
			svc.recordUsage("acme", "push_count");
		}
		svc.recordUsage("acme", "worker_dispatches");
		// 空租户记 default；字段白名单外（含注入形态）拒绝
		svc.recordUsage(null, "executions");
		assertThrows(IllegalArgumentException.class, () -> svc.recordUsage("acme", "executions=999"));
		assertThrows(IllegalArgumentException.class, () -> svc.recordUsage("acme", "bogus"));

		List<Map<String, Object>> usage = svc.usageList(null);
		assertEquals(2, usage.size());
		Map<String, Object> acme = usage.stream()
				.filter(u -> "acme".equals(u.get("tenantId"))).findFirst().orElseThrow();
		assertEquals(YearMonth.now().toString(), acme.get("month"));
		assertEquals(2, acme.get("executions"));
		assertEquals(3, acme.get("aiCalls"));
		assertEquals(10, acme.get("pushCount"));
		assertEquals(1, acme.get("workerDispatches"));
		// 2*0.01 + 3*0.05 + 10*0.001 = 0.18
		assertEquals(0.18, (Double) acme.get("estimatedCostCny"), 1e-9);
		assertEquals(0.01, PlatformService.estimatedCostCny(1, 0, 0), 1e-9);
		assertTrue(svc.usageList("2000-01").isEmpty());
		assertThrows(IllegalArgumentException.class, () -> svc.usageList("2026-13"));

		// 配额：默认 0=不限；设 0.10 超额 false；等于费用不算超；改回 0 不限
		assertTrue(svc.quotaCheck("acme"));
		assertTrue(svc.quotaCheck("no-such-tenant"));
		assertEquals(0.10, (Double) svc.setTenantQuota("acme", 0.10).get("monthlyQuotaCny"), 1e-9);
		assertFalse(svc.quotaCheck("acme"));
		svc.setTenantQuota("acme", 0.18);
		assertTrue(svc.quotaCheck("acme"));
		svc.setTenantQuota("acme", 0);
		assertTrue(svc.quotaCheck("acme"));
		assertThrows(IllegalArgumentException.class, () -> svc.setTenantQuota("acme", -1));
		assertThrows(IllegalArgumentException.class, () -> svc.setTenantQuota("missing", 10));

		// 只有实际队列执行被受理后才增加用量。未创建的执行和其他租户拒绝。
		svc.workerRegister("node-a", "http://127.0.0.1:9001", "crawl", "acme");
		assertThrows(IllegalArgumentException.class, () -> svc.recordAcceptedQueueDispatch("unknown", "flow-1", "acme"));
		fake.addRow("sp_execution_record", Map.of("id", "exec-dispatch", "flow_id", "flow-1", "status", "QUEUED"));
		assertThrows(IllegalArgumentException.class, () -> svc.recordAcceptedQueueDispatch("exec-dispatch", "flow-1", "other"));
		svc.recordAcceptedQueueDispatch("exec-dispatch", "flow-1", "acme");
		svc.recordAcceptedQueueDispatch("exec-dispatch", "flow-1", "acme"); // 同 execution 不重复记账
		var dispatch = svc.lineageList("flow-1", 10, "acme");
		assertEquals(1,dispatch.size());
		assertEquals("exec-dispatch", dispatch.get(0).get("executionId"));
		assertEquals("DISPATCH", dispatch.get(0).get("eventType"));
		Map<String, Object> after = svc.usageList(null).stream()
				.filter(u -> "acme".equals(u.get("tenantId"))).findFirst().orElseThrow();
		assertEquals(2, after.get("workerDispatches"));
		assertEquals(3, after.get("executions"));
	}

	@Test
	void dingtalkSignedUrlDeterministicAndOfficialAlgorithm() throws Exception {
		String endpoint = "https://oapi.dingtalk.com/robot/send?access_token=abc";
		String secret = "SECtest-secret";
		long ts = 1_700_000_000_000L;
		String signed = PlatformService.dingtalkSignedUrl(endpoint, secret, ts);
		// 确定性：同输入同输出；含 timestamp/sign 且拼在已有查询参之后
		assertEquals(signed, PlatformService.dingtalkSignedUrl(endpoint, secret, ts));
		assertTrue(signed.startsWith(endpoint + "&timestamp=" + ts + "&sign="), signed);
		// 与官方算法独立复算一致：HmacSHA256(ts+"\n"+secret) -> Base64 -> URLEncode
		Mac mac = Mac.getInstance("HmacSHA256");
		mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
		String expectedSign = URLEncoder.encode(Base64.getEncoder().encodeToString(
				mac.doFinal((ts + "\n" + secret).getBytes(StandardCharsets.UTF_8))),
				StandardCharsets.UTF_8);
		assertEquals(endpoint + "&timestamp=" + ts + "&sign=" + expectedSign, signed);
		// 无查询参时用 ? 连接；不同 secret 签名不同；无 secret 原样返回
		String noQuery = PlatformService.dingtalkSignedUrl(
				"https://oapi.dingtalk.com/robot/send", secret, ts);
		assertTrue(noQuery.contains("?timestamp=" + ts + "&sign="), noQuery);
		assertFalse(signed.equals(PlatformService.dingtalkSignedUrl(endpoint, "other", ts)));
		assertEquals(endpoint, PlatformService.dingtalkSignedUrl(endpoint, null, ts));
		assertEquals(endpoint, PlatformService.dingtalkSignedUrl(endpoint, " ", ts));
	}

	@Test
	void pushDingtalkSecretNotEchoedAndDispatchSignedAndCounted() throws Exception {
		PlatformService svc = new PlatformService(new FakeJdbc());
		AtomicReference<String> query = new AtomicReference<>();
		HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.createContext("/push", exchange -> {
			query.set(exchange.getRequestURI().getRawQuery());
			exchange.getRequestBody().readAllBytes();
			exchange.sendResponseHeaders(200, -1);
			exchange.close();
		});
		server.start();
		// 本地测试服务器是私网地址，放行 SSRF 护栏（测后恢复）
		String prevAllowPrivate = System.getProperty("crawler.ssrf.allow-private");
		System.setProperty("crawler.ssrf.allow-private", "true");
		try {
			String endpoint = "http://127.0.0.1:" + server.getAddress().getPort()
					+ "/push?access_token=abc";
			Map<String, Object> device = svc.pushRegister("alice", "dingtalk", endpoint, "SECxyz");
			assertEquals(Boolean.TRUE, device.get("hasSecret"));
			assertFalse(device.containsKey("secret"));
			// 重复注册不带 secret 保留原密钥；带新 secret 更新
			assertEquals(Boolean.TRUE,
					svc.pushRegister("alice", "dingtalk", endpoint).get("hasSecret"));
			List<Map<String, Object>> listed = svc.pushList("alice");
			assertEquals(1, listed.size());
			assertEquals(Boolean.TRUE, listed.get(0).get("hasSecret"));
			assertFalse(listed.get(0).containsKey("secret"));

			List<Map<String, Object>> results = svc.pushDispatch("标题", "正文", "default", "alice");
			assertEquals(1, results.size());
			// 沙箱环境可能拦截 TCP（含 loopback）：连不上时跳过网络段断言，
			// CI/本地可连时下面签名请求与用量断言照常真跑
			assumeTrue(Boolean.TRUE.equals(results.get(0).get("ok")),
					"本地推送服务器不可达，跳过网络段: " + results.get(0).get("error"));
			// 实际请求带 timestamp/sign，且结果里 endpoint 不泄露签名
			assertNotNull(query.get());
			assertTrue(query.get().contains("timestamp="), query.get());
			assertTrue(query.get().contains("sign="), query.get());
			assertFalse(String.valueOf(results.get(0).get("endpoint")).contains("sign="));
			// 成功一条记 default 租户 push_count（设备表无租户）
			Map<String, Object> usage = svc.usageList(null).stream()
					.filter(u -> "default".equals(u.get("tenantId"))).findFirst().orElseThrow();
			assertEquals(1, usage.get("pushCount"));
		} finally {
			if (prevAllowPrivate == null) {
				System.clearProperty("crawler.ssrf.allow-private");
			} else {
				System.setProperty("crawler.ssrf.allow-private", prevAllowPrivate);
			}
			server.stop(0);
		}
	}


	@Test
	void marketPublishRedactsSecretsAndTenantGuardsPrivateItems() {
		PlatformService svc = new PlatformService(new FakeJdbc());
		String secretContent = "{\"url\":\"https://user:pass123@example.com/x?token=abc123&ok=1\","
				+ "\"password\":\"p@ss\",\"apiKey\":\"key-123\",\"credentialRef\":\"cred-1\","
				+ "\"headers\":\"Authorization: Bearer bearer-123\\nCookie: sid=cookie-123\"}";
		Map<String, Object> pub = svc.marketPublish(Map.of("type", "flow", "name", "公开模板",
				"description", "secret=desc-secret", "content", secretContent, "visibility", "public"), "acme", "alice");
		String pubId = String.valueOf(pub.get("id"));
		String installed = String.valueOf(svc.marketInstall(pubId, "other").get("content"));
		for (String leaked : List.of("pass123", "abc123", "p@ss", "key-123", "bearer-123", "cookie-123")) {
			assertFalse(installed.contains(leaked), leaked + " in " + installed);
		}
		assertTrue(installed.contains("credentialRef"), installed);
		assertTrue(installed.contains("cred-1"), installed);
		assertFalse(String.valueOf(svc.marketList("flow", "公开模板", "other").get(0).get("description")).contains("desc-secret"));
		// public 可跨租户安装，但不可跨租户删除
		assertThrows(IllegalArgumentException.class, () -> svc.marketDelete(pubId, "other"));
		assertEquals(1, svc.marketList("flow", "公开模板", "other").size());

		Map<String, Object> priv = svc.marketPublish(Map.of("type", "plugin", "name", "私有插件",
				"content", "{\"kind\":\"plugin\"}", "visibility", "private"), "acme", "alice");
		String privId = String.valueOf(priv.get("id"));
		assertEquals(0, svc.marketList("plugin", "私有插件", "other").size());
		assertEquals(1, svc.marketList("plugin", "私有插件", "acme").size());
		assertThrows(IllegalArgumentException.class, () -> svc.marketInstall(privId, "other"));
		assertThrows(IllegalArgumentException.class, () -> svc.marketDelete(privId, "other"));
		assertNotNull(svc.marketInstall(privId, "acme"));
		svc.marketDelete(privId, "acme");
		assertEquals(0, svc.marketList("plugin", "私有插件", "acme").size());
	}

	@Test
	void workerTenantIsolationFourGroups() {
		FakeJdbc fake = new FakeJdbc();
		PlatformService svc = new PlatformService(fake);
		fake.addRow("sp_flow", Map.of("id", "flow-acme", "tenant_id", "acme"));
		fake.addRow("sp_flow", Map.of("id", "flow-none", "tenant_id", "missing-tenant"));
		// 1 注册：同名不同租户是两个节点
		Map<String, Object> a = svc.workerRegister("node", "http://a.example", "crawl", "acme");
		Map<String, Object> b = svc.workerRegister("node", "http://b.example", "crawl", "other");
		assertFalse(a.get("id").equals(b.get("id")));
		// 2 列表/心跳：只见本租户，跨租户心跳被拒
		assertEquals(1, svc.workerList("acme").size());
		assertEquals("acme", svc.workerList("acme").get(0).get("tenantId"));
		assertThrows(IllegalArgumentException.class,
				() -> svc.workerHeartbeat(String.valueOf(a.get("id")), 1, "other"));
		svc.workerHeartbeat(String.valueOf(a.get("id")), 90, "acme");
		svc.workerHeartbeat(String.valueOf(b.get("id")), 1, "other");
		// 3 注册节点与心跳不增加派发用量，也不宣称任务已被节点受理。
		assertTrue(svc.lineageList("flow-acme", 10, "acme").isEmpty());
		assertTrue(svc.usageList(null, "acme").isEmpty());
		assertTrue(svc.workerList("missing-tenant").isEmpty());
	}

	@Test
	void qualityScoreIsSuggestionOnlyAndLineageSampleChain() {
		PlatformService svc = new PlatformService(new FakeJdbc());
		Map<String, Object> score = PlatformService.scoreQuality("FAILED", "SELECTOR_BROKEN", 0,
				"{\"rowCount\":0,\"fieldCount\":1,\"duplicateRate\":0,\"fields\":[{\"name\":\"title\",\"emptyRate\":1}]}");
		assertEquals("suggestion-only", score.get("repairMode"));
		assertEquals(Boolean.FALSE, score.get("autoRepairApplied"));
		assertEquals(Boolean.TRUE, score.get("requiresHumanConfirmation"));
		// 血缘样本链：START -> NODE -> OUTPUT 同 execution/flow 可串联导出
		svc.lineageRecord("exec-sample", "flow-sample", null, "START", "开始");
		svc.lineageRecord("exec-sample", "flow-sample", "node-1", "NODE", "提取 10 行");
		svc.lineageRecord("exec-sample", "flow-sample", "node-2", "OUTPUT", "输出 10 行");
		List<Map<String, Object>> chain = svc.lineageList("flow-sample", 10);
		assertEquals(3, chain.size());
		assertTrue(chain.stream().allMatch(r -> "exec-sample".equals(r.get("executionId"))));
		String csv = svc.lineageExportCsv("flow-sample");
		assertTrue(csv.contains("START") && csv.contains("NODE") && csv.contains("OUTPUT"), csv);
	}

	@Test
	void tenantScopedListsLineageQualityAndPushDoNotCrossBoundaries() {
		FakeJdbc fake = new FakeJdbc();
		PlatformService svc = new PlatformService(fake);
		svc.createTenant("acme", "Acme");
		svc.createTenant("other", "Other");
		assertEquals(List.of("acme"), svc.listTenants("acme").stream().map(r -> r.get("code")).toList());
		svc.recordUsage("acme", "executions");
		svc.recordUsage("other", "executions");
		assertEquals(List.of("acme"), svc.usageList(null, "acme").stream().map(r -> r.get("tenantId")).toList());

		svc.lineageRecord("exec-a", "flow-a", null, "OUTPUT", "acme data", "acme");
		svc.lineageRecord("exec-b", "flow-b", null, "OUTPUT", "other data", "other");
		fake.addRow("sp_lineage_event", Map.of("id", "legacy", "flow_id", "flow-a", "detail", "legacy unknown owner"));
		assertEquals(1, svc.lineageList(null, 10, "acme").size());
		assertTrue(svc.lineageList("flow-b", 10, "acme").isEmpty());
		String csv = svc.lineageExportCsv(null, "acme");
		assertTrue(csv.contains("acme data"));
		assertFalse(csv.contains("other data"));
		assertFalse(csv.contains("legacy"));

		fake.addRow("sp_flow", Map.of("id", "flow-a", "tenant_id", "acme"));
		fake.addRow("sp_flow", Map.of("id", "flow-b", "tenant_id", "other"));
		fake.addRow("sp_flow_trash", Map.of("id", "trash-a", "tenant_id", "acme"));
		fake.addRow("sp_execution_record", Map.of("id", "exec-a", "flow_id", "flow-a", "status", "SUCCESS"));
		fake.addRow("sp_execution_record", Map.of("id", "exec-b", "flow_id", "flow-b", "status", "SUCCESS"));
		fake.addRow("sp_execution_record", Map.of("id", "exec-trash", "flow_id", "trash-a", "status", "SUCCESS"));
		fake.addRow("sp_execution_record", Map.of("id", "unknown", "status", "SUCCESS"));
		assertEquals("exec-a", svc.qualityScore("exec-a", "acme").get("executionId"));
		assertEquals("exec-trash", svc.qualityScore("exec-trash", "acme").get("executionId"));
		assertThrows(IllegalArgumentException.class, () -> svc.qualityScore("exec-b", "acme"));
		assertThrows(IllegalArgumentException.class, () -> svc.qualityScore("unknown", "acme"));

		// All URLs remain blocked by the default private-address guard; no external request.
		var a = svc.pushRegister("alice", "web", "http://127.0.0.1:9/a", null, "acme");
		var b = svc.pushRegister("alice", "web", "http://127.0.0.1:9/a", null, "other");
		svc.pushRegister("bob", "web", "http://127.0.0.1:9/b", null, "acme");
		fake.addRow("sp_push_device", Map.of("id", "legacy", "username", "alice", "enabled", "1",
				"endpoint", "http://127.0.0.1:9/legacy"));
		assertFalse(a.get("id").equals(b.get("id")));
		assertEquals(List.of(a.get("id")), svc.pushList("acme", "alice").stream().map(r -> r.get("id")).toList());
		assertEquals(List.of(a.get("id")), svc.pushDispatch("title", "body", "acme", "alice").stream().map(r -> r.get("id")).toList());
		assertThrows(IllegalArgumentException.class, () -> svc.pushDispatch("title", "body", "acme", ""));
	}

	/** 内存假 JdbcTemplate：只支持 PlatformService 实际用到的 SQL 形态。 */
	static final class FakeJdbc extends JdbcTemplate {
		private final Map<String, List<Map<String, Object>>> tables = new LinkedHashMap<>();

		List<Map<String, Object>> rows(String table) {
			return tables.computeIfAbsent(table, k -> new ArrayList<>());
		}

		void addRow(String table, Map<String, Object> row) {
			rows(table).add(new LinkedHashMap<>(row));
		}

		@Override
		public List<Map<String, Object>> queryForList(String sql) {
			return queryForList(sql, new Object[0]);
		}

		@Override
		public List<Map<String, Object>> queryForList(String sql, Object... args) {
			String table = tableOf(sql);
			List<Map<String, Object>> filtered;
			if (sql.contains("exists(select 1 from sp_flow f")) {
				// Exercise the authorization predicates against independently seeded ownership.
				assertTrue(sql.contains("coalesce(f.tenant_id,'default')=?"));
				assertTrue(sql.contains("exists(select 1 from sp_flow_trash f where f.id=r.flow_id and f.tenant_id=?)"));
				filtered = new ArrayList<>(rows(table));
				filtered.removeIf(r -> !args[0].equals(r.get("id"))
						|| rows("sp_flow").stream().noneMatch(f -> java.util.Objects.equals(f.get("id"), r.get("flow_id"))
								&& args[1].equals(f.getOrDefault("tenant_id", "default")))
						&& rows("sp_flow_trash").stream().noneMatch(f -> java.util.Objects.equals(f.get("id"), r.get("flow_id"))
								&& args[2].equals(f.get("tenant_id"))));
			} else filtered = filter(sql, args, rows(table));
			Matcher limit = Pattern.compile("limit (\\d+|\\?)").matcher(sql);
			if (limit.find()) {
				int lim = "?".equals(limit.group(1))
						? ((Number) args[args.length - 1]).intValue()
						: Integer.parseInt(limit.group(1));
				if (filtered.size() > lim) {
					filtered = filtered.subList(0, lim);
				}
			}
			String select = sql.substring("select ".length(), sql.indexOf(" from "));
			List<Map<String, Object>> result = new ArrayList<>();
			for (Map<String, Object> row : filtered) {
				Map<String, Object> projected = new LinkedHashMap<>();
				for (String item : select.split(",")) {
					String[] parts = item.trim().split(" as ");
					projected.put(parts.length > 1 ? parts[1].trim() : parts[0].trim(),
							row.get(parts[0].trim()));
				}
				result.add(projected);
			}
			return result;
		}

		@Override
		public <T> T queryForObject(String sql, Class<T> requiredType) {
			return queryForObject(sql, requiredType, new Object[0]);
		}

		@Override
		@SuppressWarnings("unchecked")
		public <T> T queryForObject(String sql, Class<T> requiredType, Object... args) {
			int count;
			if (sql.contains("coalesce(tenant_id,'default')=?")) {
				count = (int) rows(tableOf(sql)).stream().filter(r -> args[0].equals(r.get("id"))
						&& args[1].equals(r.getOrDefault("tenant_id", "default"))).count();
			} else count = filter(sql, args, rows(tableOf(sql))).size();
			if (requiredType == Long.class) {
				return (T) Long.valueOf(count);
			}
			return (T) Integer.valueOf(count);
		}

		@Override
		public int update(String sql, Object... args) {
			String lower = sql.toLowerCase(Locale.ROOT);
			if (lower.startsWith("insert into")) {
				Matcher m = Pattern.compile("insert into (\\w+)\\(([^)]+)\\) values\\((.+)\\)")
						.matcher(sql);
				assertTrue(m.matches(), sql);
				String[] cols = m.group(2).split(",");
				String[] vals = m.group(3).split(",");
				Map<String, Object> row = new LinkedHashMap<>();
				int argIdx = 0;
				for (int i = 0; i < cols.length; i++) {
					row.put(cols[i].trim(), literal(vals[i].trim(), args, argIdx));
					if ("?".equals(vals[i].trim())) {
						argIdx++;
					}
				}
				rows(m.group(1)).add(row);
				return 1;
			}
			if (lower.startsWith("delete from")) {
				Matcher where = Pattern.compile("(\\w+)=\\?").matcher(sql);
				List<String> cols = new ArrayList<>();
				while (where.find()) cols.add(where.group(1));
				return rows(tableOf(sql)).removeIf(r -> {
					for (int i = 0; i < cols.size(); i++) {
						if (!String.valueOf(args[i]).equals(String.valueOf(r.get(cols.get(i))))) return false;
					}
					return true;
				}) ? 1 : 0;
			}
			// update t set a=?,b=b+1,c='1' where x=? and y=?（where 参数在最后）
			Matcher m = Pattern.compile("update (\\w+) set (.+) where (.+)").matcher(sql);
			assertTrue(m.matches(), sql);
			String[] whereCols = m.group(3).split(" and ");
			int whereArgStart = args.length - whereCols.length;
			int updated = 0;
			for (Map<String, Object> row : rows(m.group(1))) {
				boolean match = true;
				for (int i = 0; i < whereCols.length; i++) {
					String col = whereCols[i].trim().replace("=?", "");
					if (!String.valueOf(args[whereArgStart + i])
							.equals(String.valueOf(row.get(col)))) {
						match = false;
						break;
					}
				}
				if (!match) {
					continue;
				}
				int argIdx = 0;
				for (String assignment : m.group(2).split(",")) {
					String[] kv = assignment.split("=", 2);
					String col = kv[0].trim();
					String val = kv[1].trim();
					if (val.equals(col + "+1")) {
						int cur = row.get(col) instanceof Number num ? num.intValue() : 0;
						row.put(col, cur + 1);
					} else {
						row.put(col, literal(val, args, argIdx));
						if ("?".equals(val)) {
							argIdx++;
						}
					}
				}
				updated++;
			}
			return updated;
		}

		private static Object literal(String val, Object[] args, int argIdx) {
			if ("?".equals(val)) {
				return args[argIdx];
			}
			if ("now()".equals(val)) {
				return new Timestamp(System.currentTimeMillis());
			}
			if (val.startsWith("'") && val.endsWith("'")) {
				return val.substring(1, val.length() - 1);
			}
			try {
				return Integer.parseInt(val);
			} catch (NumberFormatException e) {
				return val;
			}
		}

		private static String tableOf(String sql) {
			Matcher m = Pattern.compile("(?:from|into|update) (sp_\\w+)").matcher(sql);
			assertTrue(m.find(), sql);
			return m.group(1);
		}

		private static List<Map<String, Object>> filter(String sql, Object[] args,
				List<Map<String, Object>> rows) {
			List<Map<String, Object>> result = new ArrayList<>(rows);
			// col=? 等值过滤（按出现顺序消费参数）
			Matcher eq = Pattern.compile("(\\w+)=\\?").matcher(sql);
			int argIdx = 0;
			while (eq.find()) {
				String col = eq.group(1);
				Object expected = args[argIdx++];
				result.removeIf(r -> !String.valueOf(expected).equals(String.valueOf(r.get(col))));
			}
			if (sql.contains("enabled='1'")) {
				result.removeIf(r -> !"1".equals(String.valueOf(r.get("enabled"))));
			}
			// col like ? 关键词组：任一列包含关键词即命中，关键词取最后一个参数
			Matcher like = Pattern.compile("(\\w+) like \\?").matcher(sql);
			List<String> likeCols = new ArrayList<>();
			while (like.find()) {
				likeCols.add(like.group(1));
			}
			if (!likeCols.isEmpty()) {
				String kw = String.valueOf(args[args.length - 1]).replace("%", "")
						.toLowerCase(Locale.ROOT);
				result.removeIf(r -> likeCols.stream().noneMatch(col ->
						String.valueOf(r.get(col)).toLowerCase(Locale.ROOT).contains(kw)));
			}
			return result;
		}
	}
}
