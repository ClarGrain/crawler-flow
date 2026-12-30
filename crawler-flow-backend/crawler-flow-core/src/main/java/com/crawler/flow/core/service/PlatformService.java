package com.crawler.flow.core.service;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import jakarta.annotation.PostConstruct;

import com.crawler.flow.core.executor.shape.ExportExecutor;
import com.crawler.flow.core.http.UrlGuard;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;

/**
 * 平台化后端：多租户 / 费用用量与配额 / 模板与插件市场 / Worker 节点注册心跳与调度 /
 * 推送设备与下发（含钉钉加签）/ 数据血缘 / 数据质量评分 / 审计导出。
 * 全部走 JdbcTemplate，SQL 兼容 MySQL 8 与 H2 MySQL 兼容模式；
 * 建表在 SchemaInitializer（ApplicationRunner），本服务 @PostConstruct 时
 * 表可能尚未建好，故初始化容错，且 listTenants/marketList 时再懒确保一次。
 */
@Service
public class PlatformService {

	public static final String DEFAULT_TENANT = "default";
	/** Worker 心跳超过该时长未更新即视为离线（查询时计算，不依赖落库状态）。 */
	public static final long WORKER_OFFLINE_MS = 90_000L;
	/** 用量估算单价（元）：执行 0.01/次、AI 调用 0.05/次、推送 0.001/条；Worker 派发已含在执行里不另计。 */
	public static final double PRICE_EXECUTION_CNY = 0.01;
	public static final double PRICE_AI_CALL_CNY = 0.05;
	public static final double PRICE_PUSH_CNY = 0.001;
	/** sp_tenant_usage 可计数列白名单（列名拼进 SQL 前必须命中，防注入）。 */
	private static final List<String> USAGE_FIELDS =
			List.of("executions", "ai_calls", "push_count", "worker_dispatches");

	private static final Logger log = LoggerFactory.getLogger(PlatformService.class);
	private static final Pattern TENANT_CODE = Pattern.compile("[a-zA-Z0-9][a-zA-Z0-9_-]{1,63}");
	private static final HttpClient HTTP = HttpClient.newBuilder()
			.connectTimeout(Duration.ofSeconds(3)).build();

	private final JdbcTemplate jdbc;

	public PlatformService(JdbcTemplate jdbc) {
		this.jdbc = jdbc;
	}

	@PostConstruct
	public void init() {
		try {
			ensureDefaultTenant();
			ensureSeedMarket();
		} catch (Exception e) {
			// 表可能还没建（SchemaInitializer 在 Runner 阶段执行），不阻断启动，查询时懒确保
			log.warn("平台初始化跳过（表可能未建，查询时会重试）: {}", e.getMessage());
		}
	}

	// ---------- 租户 ----------

	public static boolean isValidTenantCode(String code) {
		return code != null && TENANT_CODE.matcher(code.trim()).matches();
	}

	public void ensureDefaultTenant() {
		Integer n = jdbc.queryForObject("select count(*) from sp_tenant where code=?",
				Integer.class, DEFAULT_TENANT);
		if (n != null && n > 0) {
			return;
		}
		try {
			jdbc.update("insert into sp_tenant(id,code,name,enabled,create_date) values(?,?,?,'1',now())",
					newId(), DEFAULT_TENANT, "默认租户");
		} catch (Exception e) {
			// 并发下唯一索引冲突等：已存在则忽略
			Integer again = jdbc.queryForObject("select count(*) from sp_tenant where code=?",
					Integer.class, DEFAULT_TENANT);
			if (again == null || again == 0) {
				throw e;
			}
		}
	}

	public List<Map<String, Object>> listTenants() { return listTenants(null); }

	/** null scope is reserved for the system administrator. */
	public List<Map<String, Object>> listTenants(String tenant) {
		ensureDefaultTenant();
		String sql = "select id,code,name,enabled,monthly_quota_cny as monthlyQuotaCny,"
				+ "create_date as createDate from sp_tenant";
		return tenant == null
				? jdbc.queryForList(sql + " order by create_date,code")
				: jdbc.queryForList(sql + " where code=? order by create_date,code", tenant);
	}

	public Map<String, Object> createTenant(String code, String name) {
		if (!isValidTenantCode(code)) {
			throw new IllegalArgumentException("租户编码不合法（2~64 位字母/数字/下划线/连字符，首字符为字母或数字）: " + code);
		}
		if (name == null || name.isBlank()) {
			throw new IllegalArgumentException("租户名称不能为空");
		}
		String c = code.trim();
		Integer dup = jdbc.queryForObject("select count(*) from sp_tenant where code=?", Integer.class, c);
		if (dup != null && dup > 0) {
			throw new IllegalArgumentException("租户已存在: " + c);
		}
		String id = newId();
		jdbc.update("insert into sp_tenant(id,code,name,enabled,create_date) values(?,?,?,'1',now())",
				id, c, trunc(name.trim(), 128));
		Map<String, Object> r = new LinkedHashMap<>();
		r.put("id", id);
		r.put("code", c);
		r.put("name", name.trim());
		r.put("enabled", "1");
		return r;
	}

	// ---------- 费用 / 用量（按租户、按月） ----------

	/**
	 * 当月用量 +1（upsert）：先 update 命中 (tenant_id,month) 唯一行，
	 * 无行则 insert；并发 insert 撞唯一索引时回退再 update 一次。
	 * field 只接受白名单列名（executions/ai_calls/push_count/worker_dispatches）。
	 */
	public void recordUsage(String tenant, String field) {
		if (field == null || !USAGE_FIELDS.contains(field)) {
			throw new IllegalArgumentException("用量字段不合法（只支持 " + USAGE_FIELDS + "）: " + field);
		}
		String tenantId = tenant == null || tenant.isBlank() ? DEFAULT_TENANT : tenant.trim();
		String month = YearMonth.now().toString();
		String updateSql = "update sp_tenant_usage set " + field + "=" + field + "+1"
				+ " where tenant_id=? and month=?";
		if (jdbc.update(updateSql, tenantId, month) > 0) {
			return;
		}
		try {
			jdbc.update("insert into sp_tenant_usage(id,tenant_id,month,executions,ai_calls,"
					+ "push_count,worker_dispatches) values(?,?,?,?,?,?,?)",
					newId(), tenantId, month,
					"executions".equals(field) ? 1 : 0,
					"ai_calls".equals(field) ? 1 : 0,
					"push_count".equals(field) ? 1 : 0,
					"worker_dispatches".equals(field) ? 1 : 0);
		} catch (Exception e) {
			// 并发下另一线程已 insert（唯一索引冲突）：回退 update；仍无行才抛
			if (jdbc.update(updateSql, tenantId, month) == 0) {
				throw e;
			}
		}
	}

	/** 某月各租户用量 + 估算费用（元）；month 为空取当月，格式 yyyy-MM。 */
	public List<Map<String, Object>> usageList(String month) { return usageList(month, null); }

	public List<Map<String, Object>> usageList(String month, String tenant) {
		String m = normalizeMonth(month);
		String sql = "select tenant_id as tenantId,month,executions,ai_calls as aiCalls,"
				+ "push_count as pushCount,worker_dispatches as workerDispatches"
				+ " from sp_tenant_usage where month=?";
		List<Map<String, Object>> rows = tenant == null
				? jdbc.queryForList(sql + " order by tenant_id", m)
				: jdbc.queryForList(sql + " and tenant_id=? order by tenant_id", m, tenant);
		List<Map<String, Object>> result = new ArrayList<>(rows.size());
		for (Map<String, Object> row : rows) {
			int executions = intOf(row.get("executions"));
			int aiCalls = intOf(row.get("aiCalls"));
			int pushCount = intOf(row.get("pushCount"));
			Map<String, Object> r = new LinkedHashMap<>();
			r.put("tenantId", row.get("tenantId"));
			r.put("month", row.get("month"));
			r.put("executions", executions);
			r.put("aiCalls", aiCalls);
			r.put("pushCount", pushCount);
			r.put("workerDispatches", intOf(row.get("workerDispatches")));
			r.put("estimatedCostCny", estimatedCostCny(executions, aiCalls, pushCount));
			result.add(r);
		}
		return result;
	}

	/** 估算费用（元）：executions*0.01 + ai_calls*0.05 + push_count*0.001，四舍五入到 4 位小数。 */
	static double estimatedCostCny(int executions, int aiCalls, int pushCount) {
		return round4(executions * PRICE_EXECUTION_CNY + aiCalls * PRICE_AI_CALL_CNY
				+ pushCount * PRICE_PUSH_CNY);
	}

	/**
	 * 配额检查：sp_tenant.monthly_quota_cny 为 0/空（或租户不存在）视为不限返回 true；
	 * 当月估算费用超过配额返回 false（恰好等于不算超额）。
	 */
	public boolean quotaCheck(String tenant) {
		String tenantId = tenant == null || tenant.isBlank() ? DEFAULT_TENANT : tenant.trim();
		List<Map<String, Object>> rows = jdbc.queryForList(
				"select code,monthly_quota_cny as monthlyQuotaCny from sp_tenant where code=?",
				tenantId);
		if (rows.isEmpty()) {
			return true;
		}
		double quota = rows.get(0).get("monthlyQuotaCny") instanceof Number num
				? num.doubleValue() : 0;
		if (quota <= 0) {
			return true;
		}
		for (Map<String, Object> usage : usageList(null, tenantId)) {
			if (tenantId.equals(usage.get("tenantId"))) {
				return ((Number) usage.get("estimatedCostCny")).doubleValue() <= quota;
			}
		}
		return true;
	}

	/** 设置租户月度费用配额（元，0=不限）；租户不存在抛 IllegalArgumentException。 */
	public Map<String, Object> setTenantQuota(String code, double monthlyQuotaCny) {
		if (code == null || code.isBlank()) {
			throw new IllegalArgumentException("租户编码不能为空");
		}
		if (monthlyQuotaCny < 0 || Double.isNaN(monthlyQuotaCny) || Double.isInfinite(monthlyQuotaCny)) {
			throw new IllegalArgumentException("monthlyQuotaCny 必须是 >=0 的金额（0=不限）: " + monthlyQuotaCny);
		}
		String c = code.trim();
		if (jdbc.update("update sp_tenant set monthly_quota_cny=? where code=?",
				monthlyQuotaCny, c) == 0) {
			throw new IllegalArgumentException("租户不存在: " + c);
		}
		Map<String, Object> r = new LinkedHashMap<>();
		r.put("code", c);
		r.put("monthlyQuotaCny", monthlyQuotaCny);
		return r;
	}

	private static String normalizeMonth(String month) {
		if (month == null || month.isBlank()) {
			return YearMonth.now().toString();
		}
		try {
			return YearMonth.parse(month.trim()).toString();
		} catch (Exception e) {
			throw new IllegalArgumentException("month 格式应为 yyyy-MM: " + month);
		}
	}

	private static int intOf(Object value) {
		return value instanceof Number num ? num.intValue() : 0;
	}

	// ---------- 市场 ----------

	/** 市场为空时插入种子条目（3 个 flow 模板 + 2 个 plugin），幂等：非空直接跳过。 */
	public void ensureSeedMarket() {
		Integer n = jdbc.queryForObject("select count(*) from sp_market_item", Integer.class);
		if (n != null && n > 0) {
			return;
		}
		seed("seed-flow-list", "flow", "网页列表采集模板", "请求列表页并用 CSS/XPath 提取标题、链接等字段，适合资讯/商品列表采集。",
				"1.0.0", "采集,列表,模板", 4.6, 128,
				seedContent("flow-template", "网页列表采集模板",
						List.of("start 开始", "request 请求列表页", "extract 提取标题/链接", "output 输出"),
						"安装后把 request 的 URL 与 extract 的选择器改成目标站点即可运行。"));
		seed("seed-flow-jsonapi", "flow", "JSON API 数据采集模板", "调用 JSON 接口并映射字段，支持分页参数与增量水位，适合开放 API 数据同步。",
				"1.0.0", "API,JSON,同步", 4.8, 96,
				seedContent("flow-template", "JSON API 数据采集模板",
						List.of("start 开始", "jsonapi 请求接口", "transform 字段映射", "output 输出"),
						"安装后填写接口地址、请求头与字段映射；有增量需求时开启水位。"));
		seed("seed-flow-csvreport", "flow", "定时导出 CSV 报表模板", "按 Cron 定时采集并导出 CSV 报表，适合日报/周报类数据交付。",
				"1.0.0", "报表,CSV,定时", 4.4, 57,
				seedContent("flow-template", "定时导出 CSV 报表模板",
						List.of("start 开始", "request 请求数据", "export 导出 CSV"),
						"安装后设置 Cron 与导出路径，报表按计划自动生成。"));
		seed("seed-plugin-dedup", "plugin", "通用去重插件", "按业务键对采集结果去重，跨执行持久化去重记录，避免重复入库。",
				"1.0.0", "去重,插件", 4.7, 83,
				seedContent("plugin", "通用去重插件",
						List.of("dedup 节点", "scope 隔离", "key 业务键"),
						"在流程中加入 dedup 节点并指定业务键字段即可启用。"));
		seed("seed-plugin-webhook", "plugin", "Webhook 通知插件", "执行完成/失败时向指定地址推送 Webhook 通知，便于接入告警与下游系统。",
				"1.0.0", "通知,Webhook,插件", 4.5, 64,
				seedContent("plugin", "Webhook 通知插件",
						List.of("webhook 节点", "成功/失败事件"),
						"在流程末尾加入 webhook 节点并填写接收地址即可。"));
	}

	private void seed(String id, String type, String name, String description, String version,
			String tags, double rating, int downloads, String content) {
		jdbc.update("insert into sp_market_item(id,type,name,description,author,version,tags,content,"
				+ "downloads,rating,visibility,tenant_id,create_date,update_date)"
				+ " values(?,?,?,?,?,?,?,?,?,?,'public',?,now(),now())",
				id, type, name, description, "crawler", version, tags, content,
				downloads, rating, DEFAULT_TENANT);
	}

	private static String seedContent(String kind, String name, List<String> parts, String usage) {
		JSONObject o = new JSONObject();
		o.put("kind", kind);
		o.put("name", name);
		JSONArray arr = new JSONArray();
		arr.addAll(parts);
		o.put("parts", arr);
		o.put("usage", usage);
		return o.toJSONString();
	}

	public List<Map<String, Object>> marketList(String type, String keyword) {
		return marketList(type, keyword, null);
	}

	/** tenant 非空时只见 public 或本租户条目；null 仅供内部兼容调用。 */
	public List<Map<String, Object>> marketList(String type, String keyword, String tenant) {
		try {
			ensureSeedMarket();
		} catch (Exception e) {
			log.debug("市场种子确保跳过: {}", e.getMessage());
		}
		StringBuilder sql = new StringBuilder("select id,type,name,description,author,version,tags,"
				+ "downloads,rating,visibility,tenant_id as tenantId,"
				+ "create_date as createDate,update_date as updateDate from sp_market_item where 1=1");
		List<Object> args = new ArrayList<>();
		if (type != null && !type.isBlank()) {
			String t = type.trim().toLowerCase(Locale.ROOT);
			if (!t.equals("flow") && !t.equals("plugin")) {
				throw new IllegalArgumentException("市场类型只支持 flow/plugin: " + type);
			}
			sql.append(" and type=?");
			args.add(t);
		}
		if (keyword != null && !keyword.isBlank()) {
			sql.append(" and (name like ? or description like ? or tags like ?)");
			String kw = "%" + keyword.trim() + "%";
			args.add(kw);
			args.add(kw);
			args.add(kw);
		}
		sql.append(" order by downloads desc,create_date desc limit 200");
		List<Map<String, Object>> rows = jdbc.queryForList(sql.toString(), args.toArray());
		if (tenant == null || tenant.isBlank()) return rows;
		String tenantId = tenant.trim();
		return rows.stream().filter(r -> "public".equalsIgnoreCase(str(r.get("visibility"), "public"))
				|| tenantId.equals(str(r.get("tenantId"), DEFAULT_TENANT))).toList();
	}

	public Map<String, Object> marketPublish(Map<String, Object> body, String tenant, String author) {
		if (body == null) {
			throw new IllegalArgumentException("发布内容不能为空");
		}
		String type = str(body.get("type"), "flow").toLowerCase(Locale.ROOT);
		if (!type.equals("flow") && !type.equals("plugin")) {
			throw new IllegalArgumentException("市场类型只支持 flow/plugin: " + type);
		}
		String name = str(body.get("name"), null);
		if (name == null || name.isBlank()) {
			throw new IllegalArgumentException("名称不能为空");
		}
		Object contentObj = body.get("content");
		String content = contentObj == null ? null
				: redactMarketContent(contentObj instanceof String s ? s : JSONObject.toJSONString(contentObj));
		if (content == null || content.isBlank()) {
			throw new IllegalArgumentException("content 不能为空（流程 XML/JSON 或插件说明）");
		}
		String visibility = str(body.get("visibility"), "public").toLowerCase(Locale.ROOT);
		if (!visibility.equals("public") && !visibility.equals("private")) {
			throw new IllegalArgumentException("visibility 只支持 public/private: " + visibility);
		}
		String tags;
		if (body.get("tags") instanceof List<?> list) {
			List<String> parts = new ArrayList<>();
			for (Object o : list) {
				if (o != null && !String.valueOf(o).isBlank()) {
					parts.add(String.valueOf(o).trim());
				}
			}
			tags = String.join(",", parts);
		} else {
			tags = str(body.get("tags"), "");
		}
		double rating = body.get("rating") instanceof Number num
				? Math.max(0, Math.min(5, num.doubleValue())) : 0;
		String id = newId();
		String tenantId = tenant == null || tenant.isBlank() ? DEFAULT_TENANT : tenant.trim();
		String authorName = author == null || author.isBlank() ? str(body.get("author"), "") : author;
		jdbc.update("insert into sp_market_item(id,type,name,description,author,version,tags,content,"
				+ "downloads,rating,visibility,tenant_id,create_date,update_date)"
				+ " values(?,?,?,?,?,?,?,?,0,?,?,?,now(),now())",
				id, type, trunc(redactMarketContent(name.trim()), 128), trunc(redactMarketContent(str(body.get("description"), "")), 512),
				trunc(authorName, 64), trunc(str(body.get("version"), "1.0.0"), 32),
				trunc(redactMarketContent(tags), 255), content, rating, visibility, tenantId);
		Map<String, Object> r = new LinkedHashMap<>();
		r.put("id", id);
		r.put("type", type);
		r.put("name", name.trim());
		r.put("version", str(body.get("version"), "1.0.0"));
		r.put("author", authorName);
		r.put("tenantId", tenantId);
		r.put("downloads", 0);
		return r;
	}

	/** 安装：返回条目 content 并把 downloads +1。 */
	public Map<String, Object> marketInstall(String id) { return marketInstall(id, null); }

	public Map<String, Object> marketInstall(String id, String tenant) {
		List<Map<String, Object>> rows = jdbc.queryForList(
				"select id,type,name,version,content,downloads,visibility,tenant_id as tenantId from sp_market_item where id=?", id);
		if (rows.isEmpty() || (tenant != null && !tenant.isBlank()
				&& !"public".equalsIgnoreCase(str(rows.get(0).get("visibility"), "public"))
				&& !tenant.trim().equals(str(rows.get(0).get("tenantId"), DEFAULT_TENANT)))) {
			throw new IllegalArgumentException("市场条目不存在: " + id);
		}
		jdbc.update("update sp_market_item set downloads=downloads+1,update_date=now() where id=?", id);
		Map<String, Object> r = new LinkedHashMap<>(rows.get(0));
		r.remove("visibility");
		int downloads = rows.get(0).get("downloads") instanceof Number num ? num.intValue() : 0;
		r.put("downloads", downloads + 1);
		return r;
	}

	public void marketDelete(String id) { marketDelete(id, null); }

	public void marketDelete(String id, String tenant) {
		int deleted = tenant == null || tenant.isBlank()
				? jdbc.update("delete from sp_market_item where id=?", id)
				: jdbc.update("delete from sp_market_item where id=? and tenant_id=?", id, tenant.trim());
		if (deleted == 0) {
			throw new IllegalArgumentException("市场条目不存在: " + id);
		}
	}


	/** 市场发布脱敏：凭据值一律替换，保留字段名与 credentialRef 引用形态。 */
	static String redactMarketContent(String text) {
		if (text == null || text.isEmpty()) return text;
		String out = text;
		out = out.replaceAll("(?i)(authorization\\s*[:=]\\s*)(?:bearer\\s+)?[^\\s\\\"'<>]+", "$1***");
		out = out.replaceAll("(?i)(cookie\\s*:\\s*)[^\\\\\"']+", "$1***");
		out = out.replaceAll("(?i)((?:sid|sessionid|session_id)\\s*=\\s*)[^\\s&;,\\\"'<>]+", "$1***");
		out = out.replaceAll("(?i)((?:password|passwd|pwd|secret|token|api[-_]?key|access[-_]?key|private[-_]?key|cookie|session)\\s*[\\\"']?\\s*[:=]\\s*[\\\"'])[^\\\"']*([\\\"'])", "$1***$2");
		out = out.replaceAll("(?i)((?:password|passwd|pwd|secret|token|api[-_]?key|access[-_]?key|private[-_]?key|cookie|session)\\s*[:=]\\s*)[^\\s&;,\\\"'<>]+", "$1***");
		out = out.replaceAll("(?i)(<(?:password|passwd|pwd|secret|token|api[-_]?key|access[-_]?key|private[-_]?key|cookie|session)>)[^<]*(</)", "$1***$2");
		out = out.replaceAll("(?i)(https?://)[^/@\\s:]+:[^/@\\s]+@", "$1***:***@");
		out = out.replaceAll("(?i)([?&](?:password|passwd|pwd|secret|token|api[-_]?key|access[-_]?key|access_token|sign|signature)=)[^&#\\s\\\"'<>]+", "$1***");
		return out;
	}

	// ---------- Worker 节点 ----------

	/** 注册（同租户同名重复注册视为重新上线，更新 endpoint/capabilities 并刷新心跳）。 */
	public Map<String, Object> workerRegister(String name, String endpoint, String capabilities, String tenant) {
		if (name == null || name.isBlank()) {
			throw new IllegalArgumentException("Worker 名称不能为空");
		}
		if (endpoint != null && !endpoint.isBlank() && !isHttpUrl(endpoint.trim())) {
			throw new IllegalArgumentException("Worker endpoint 必须是 http/https 地址: " + endpoint);
		}
		String tenantId = tenant == null || tenant.isBlank() ? DEFAULT_TENANT : tenant.trim();
		List<Map<String, Object>> existing = jdbc.queryForList(
				"select id from sp_worker_node where name=? and tenant_id=?", name.trim(), tenantId);
		String id;
		if (!existing.isEmpty()) {
			id = String.valueOf(existing.get(0).get("id"));
			jdbc.update("update sp_worker_node set endpoint=?,capabilities=?,status='ONLINE',"
					+ "last_heartbeat=now() where id=?",
					trunc(endpoint == null ? "" : endpoint.trim(), 512),
					trunc(capabilities == null ? "" : capabilities, 512), id);
		} else {
			id = newId();
			jdbc.update("insert into sp_worker_node(id,name,endpoint,capabilities,status,load_pct,"
					+ "last_heartbeat,tenant_id,create_date) values(?,?,?,?,'ONLINE',0,now(),?,now())",
					id, trunc(name.trim(), 128), trunc(endpoint == null ? "" : endpoint.trim(), 512),
					trunc(capabilities == null ? "" : capabilities, 512), tenantId);
		}
		Map<String, Object> r = new LinkedHashMap<>();
		r.put("id", id);
		r.put("name", name.trim());
		r.put("endpoint", endpoint == null ? "" : endpoint.trim());
		r.put("capabilities", capabilities == null ? "" : capabilities);
		r.put("status", "ONLINE");
		r.put("tenantId", tenantId);
		return r;
	}

	public Map<String, Object> workerHeartbeat(String id, Integer loadPct) {
		return workerHeartbeat(id, loadPct, null);
	}

	public Map<String, Object> workerHeartbeat(String id, Integer loadPct, String tenant) {
		boolean scoped = tenant != null && !tenant.isBlank();
		String where = scoped ? " where id=? and tenant_id=?" : " where id=?";
		int n;
		if (loadPct == null) {
			n = scoped ? jdbc.update("update sp_worker_node set status='ONLINE',last_heartbeat=now()" + where, id, tenant.trim())
					: jdbc.update("update sp_worker_node set status='ONLINE',last_heartbeat=now()" + where, id);
		} else {
			n = scoped ? jdbc.update("update sp_worker_node set status='ONLINE',load_pct=?,last_heartbeat=now()" + where,
					Math.max(0, Math.min(100, loadPct)), id, tenant.trim())
					: jdbc.update("update sp_worker_node set status='ONLINE',load_pct=?,last_heartbeat=now()" + where,
					Math.max(0, Math.min(100, loadPct)), id);
		}
		if (n == 0) {
			throw new IllegalArgumentException("Worker 节点不存在: " + id);
		}
		Map<String, Object> r = new LinkedHashMap<>();
		r.put("id", id);
		r.put("status", "ONLINE");
		if (loadPct != null) {
			r.put("loadPct", Math.max(0, Math.min(100, loadPct)));
		}
		return r;
	}

	/** 查询时按心跳计算状态：超过 90s 无心跳（或从无心跳）标 OFFLINE。 */
	public List<Map<String, Object>> workerList() { return workerList(null); }

	public List<Map<String, Object>> workerList(String tenant) {
		String sql = "select id,name,endpoint,capabilities,status,load_pct as loadPct,"
				+ "last_heartbeat as lastHeartbeat,tenant_id as tenantId,create_date as createDate"
				+ " from sp_worker_node";
		List<Map<String, Object>> rows = tenant == null || tenant.isBlank()
				? jdbc.queryForList(sql + " order by create_date")
				: jdbc.queryForList(sql + " where tenant_id=? order by create_date", tenant.trim());
		long now = System.currentTimeMillis();
		List<Map<String, Object>> result = new ArrayList<>(rows.size());
		for (Map<String, Object> row : rows) {
			Map<String, Object> r = new LinkedHashMap<>(row);
			Long heartbeat = toMillis(row.get("lastHeartbeat"));
			r.put("status", workerStatus(heartbeat, now));
			r.put("heartbeatAgeSeconds", heartbeat == null ? null : Math.max(0, (now - heartbeat) / 1000));
			result.add(r);
		}
		return result;
	}

	static String workerStatus(Long lastHeartbeatMillis, long nowMillis) {
		return lastHeartbeatMillis != null && nowMillis - lastHeartbeatMillis <= WORKER_OFFLINE_MS
				? "ONLINE" : "OFFLINE";
	}

	/**
	 * Accounting for a real, newly accepted queue dispatch only. The registry has no
	 * authenticated Worker-to-engine identity or remote execution protocol; it is not
	 * proof that a registered endpoint accepted a task. The execution ID also acts as
	 * the dispatch ledger key so this accounting cannot be applied twice.
	 */
	@org.springframework.transaction.annotation.Transactional
	public void recordAcceptedQueueDispatch(String executionId, String flowId, String tenant) {
		if (tenant == null || tenant.isBlank() || executionId == null || executionId.isBlank()
				|| flowId == null || flowId.isBlank()
				|| jdbc.queryForObject("select count(*) from sp_flow where id=? and coalesce(tenant_id,'default')=?", Integer.class, flowId, tenant) != 1
				|| jdbc.queryForObject("select count(*) from sp_execution_record where id=? and flow_id=?", Integer.class, executionId, flowId) != 1)
			throw new IllegalArgumentException("未找到本租户已受理执行");
		// A duplicate call for this execution cannot increment usage twice.
		if (jdbc.queryForObject("select count(*) from sp_lineage_event where id=? and tenant_id=? and flow_id=?",
				Integer.class, executionId, tenant, flowId) == 1) return;
		jdbc.update("insert into sp_lineage_event(id,execution_id,flow_id,node_id,event_type,detail,tenant_id,create_date)"
				+ " values(?,?,?,?,?,?,?,now())",
				executionId, executionId, flowId, null, "DISPATCH", "统一执行队列已受理（未指定远程节点）", tenant);
		recordUsage(tenant, "worker_dispatches");
		recordUsage(tenant, "executions");
	}

	// ---------- 推送设备 ----------

	/** 注册推送设备（无加签密钥的旧签名，保留兼容）。 */
	Map<String, Object> pushRegister(String username, String platform, String endpoint) {
		return pushRegister(username, platform, endpoint, null);
	}

	/**
	 * 注册推送设备（同用户同 endpoint 重复注册视为更新平台并重新启用）。
	 * secret 为钉钉机器人加签密钥（选填）：传入非空时更新，传空保留原有密钥；
	 * 返回与列表都不回显 secret，只回 hasSecret。
	 */
	Map<String, Object> pushRegister(String username, String platform, String endpoint,
			String secret) {
		return pushRegister(username, platform, endpoint, secret, DEFAULT_TENANT);
	}

	public Map<String, Object> pushRegister(String username, String platform, String endpoint,
			String secret, String tenant) {
		if (tenant == null || tenant.isBlank()) throw new IllegalArgumentException("租户不能为空");
		if (username == null || username.isBlank()) {
			throw new IllegalArgumentException("用户名不能为空");
		}
		if (platform == null || platform.isBlank()) {
			throw new IllegalArgumentException("platform 不能为空（如 web/android/ios）");
		}
		if (endpoint == null || !isHttpUrl(endpoint.trim())) {
			throw new IllegalArgumentException("推送 endpoint 必须是 http/https 地址");
		}
		String ep = trunc(endpoint.trim(), 1024);
		String sec = secret == null || secret.isBlank() ? null : trunc(secret.trim(), 255);
		List<Map<String, Object>> existing = jdbc.queryForList(
				"select id,secret from sp_push_device where username=? and endpoint=? and tenant_id=?",
				username.trim(), ep, tenant);
		String id;
		boolean hasSecret;
		if (!existing.isEmpty()) {
			id = String.valueOf(existing.get(0).get("id"));
			if (sec != null) {
				jdbc.update("update sp_push_device set platform=?,secret=?,enabled='1' where id=? and tenant_id=? and username=?",
						trunc(platform.trim(), 32), sec, id, tenant, username.trim());
				hasSecret = true;
			} else {
				jdbc.update("update sp_push_device set platform=?,enabled='1' where id=? and tenant_id=? and username=?",
						trunc(platform.trim(), 32), id, tenant, username.trim());
				Object old = existing.get(0).get("secret");
				hasSecret = old != null && !String.valueOf(old).isBlank();
			}
		} else {
			id = newId();
			jdbc.update("insert into sp_push_device(id,username,platform,endpoint,secret,tenant_id,enabled,create_date)"
					+ " values(?,?,?,?,?,?,'1',now())",
					id, trunc(username.trim(), 64), trunc(platform.trim(), 32), ep, sec, tenant);
			hasSecret = sec != null;
		}
		Map<String, Object> r = new LinkedHashMap<>();
		r.put("id", id);
		r.put("username", username.trim());
		r.put("platform", platform.trim());
		r.put("endpoint", ep);
		r.put("hasSecret", hasSecret);
		r.put("enabled", "1");
		return r;
	}

	/** Internal compatibility for the legacy default-tenant callers. */
	List<Map<String, Object>> pushList(String username) {
		return pushList(DEFAULT_TENANT, username);
	}

	/** The HTTP caller always supplies its authenticated username, never a body parameter. */
	public List<Map<String, Object>> pushList(String tenant, String username) {
		if (tenant == null || tenant.isBlank() || username == null || username.isBlank())
			throw new IllegalArgumentException("推送设备查询必须指定租户与账户");
		List<Map<String, Object>> rows = jdbc.queryForList(
				"select id,username,platform,endpoint,secret,enabled,create_date as createDate"
				+ " from sp_push_device where tenant_id=? and username=? order by create_date desc limit 200",
				tenant, username.trim());
		List<Map<String, Object>> result = new ArrayList<>(rows.size());
		for (Map<String, Object> row : rows) {
			Map<String, Object> r = new LinkedHashMap<>(row);
			Object sec = r.remove("secret");
			r.put("hasSecret", sec != null && !String.valueOf(sec).isBlank());
			result.add(r);
		}
		return result;
	}

	/**
	 * 已认证的测试推送仅向本租户、本账户启用设备发送；逐个返回结果。
	 * 每成功一条按实际租户记 push_count。
	 */
	public List<Map<String, Object>> pushDispatch(String title, String body, String tenant, String username) {
		if (tenant == null || tenant.isBlank() || username == null || username.isBlank())
			throw new IllegalArgumentException("推送测试必须指定租户与账户");
		List<Map<String, Object>> devices = jdbc.queryForList(
				"select id,username,platform,endpoint,secret from sp_push_device where enabled='1' and tenant_id=? and username=?"
				+ " order by create_date limit 200", tenant, username);
		List<Map<String, Object>> results = new ArrayList<>(devices.size());
		for (Map<String, Object> d : devices) {
			Map<String, Object> r = new LinkedHashMap<>();
			r.put("id", d.get("id"));
			r.put("username", d.get("username"));
			r.put("platform", d.get("platform"));
			r.put("endpoint", d.get("endpoint"));
			try {
				UrlGuard.assertPublicUrl(String.valueOf(d.get("endpoint"))); // SSRF 护栏：校验失败走 catch 记 ok=false
				String platform = String.valueOf(d.get("platform"));
				JSONObject payload = buildPushPayload(platform, title, body);
				String url = String.valueOf(d.get("endpoint"));
				String secret = str(d.get("secret"), null);
				if (isDingtalk(platform) && secret != null && !secret.isBlank()) {
					url = dingtalkSignedUrl(url, secret.trim(), System.currentTimeMillis());
				}
				HttpRequest request = HttpRequest.newBuilder(URI.create(url))
						.timeout(Duration.ofSeconds(3))
						.header("Content-Type", "application/json;charset=UTF-8")
						.POST(HttpRequest.BodyPublishers.ofString(payload.toJSONString(), StandardCharsets.UTF_8))
						.build();
				HttpResponse<String> resp = HTTP.send(request, HttpResponse.BodyHandlers.ofString());
				boolean ok = resp.statusCode() >= 200 && resp.statusCode() < 300;
				r.put("ok", ok);
				r.put("statusCode", resp.statusCode());
				r.put("error", null);
				if (ok) {
					try {
						recordUsage(tenant, "push_count");
					} catch (Exception e) {
						log.warn("推送用量记录失败: {}", e.getMessage());
					}
				}
			} catch (Exception e) {
				r.put("ok", false);
				r.put("statusCode", null);
				r.put("error", e.getClass().getSimpleName() + ": " + e.getMessage());
			}
			results.add(r);
		}
		return results;
	}

	/** 推送报文格式：wecom 企业微信机器人 / dingtalk 钉钉机器人 / 其余通用 JSON */
	public static JSONObject buildPushPayload(String platform, String title, String body) {
		String t = title == null ? "" : title;
		String b = body == null ? "" : body;
		String text = t.isBlank() ? b : (b.isBlank() ? t : t + "\n" + b);
		JSONObject payload = new JSONObject();
		String p = platform == null ? "" : platform.trim().toLowerCase(Locale.ROOT);
		if (p.equals("wecom") || p.equals("wechat-work") || p.equals("qywx")) {
			payload.put("msgtype", "text");
			JSONObject inner = new JSONObject();
			inner.put("content", text);
			payload.put("text", inner);
		} else if (p.equals("dingtalk") || p.equals("dingding")) {
			payload.put("msgtype", "text");
			JSONObject inner = new JSONObject();
			inner.put("content", text);
			payload.put("text", inner);
			JSONObject at = new JSONObject();
			at.put("isAtAll", false);
			payload.put("at", at);
		} else {
			payload.put("title", t);
			payload.put("body", b);
			payload.put("platform", platform);
		}
		return payload;
	}

	static boolean isDingtalk(String platform) {
		String p = platform == null ? "" : platform.trim().toLowerCase(Locale.ROOT);
		return p.equals("dingtalk") || p.equals("dingding");
	}

	/**
	 * 钉钉机器人加签（官方算法）：stringToSign = timestamp + "\n" + secret，
	 * sign = URLEncode(Base64(HmacSHA256(stringToSign, secret)))，
	 * 拼到 endpoint 查询参 timestamp/sign（endpoint 已有查询参时用 & 连接）。
	 * endpoint/secret 为空时原样返回 endpoint。
	 */
	public static String dingtalkSignedUrl(String endpoint, String secret, long timestamp) {
		if (endpoint == null || endpoint.isBlank() || secret == null || secret.isBlank()) {
			return endpoint;
		}
		try {
			String stringToSign = timestamp + "\n" + secret;
			Mac mac = Mac.getInstance("HmacSHA256");
			mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
			String sign = URLEncoder.encode(
					Base64.getEncoder().encodeToString(
							mac.doFinal(stringToSign.getBytes(StandardCharsets.UTF_8))),
					StandardCharsets.UTF_8);
			String sep = endpoint.contains("?")
					? (endpoint.endsWith("?") || endpoint.endsWith("&") ? "" : "&")
					: "?";
			return endpoint + sep + "timestamp=" + timestamp + "&sign=" + sign;
		} catch (Exception e) {
			throw new IllegalStateException("钉钉加签失败: " + e.getMessage(), e);
		}
	}

	// ---------- 数据血缘 ----------

	String lineageRecord(String executionId, String flowId, String nodeId,
			String eventType, String detail) {
		return lineageRecord(executionId, flowId, nodeId, eventType, detail, DEFAULT_TENANT);
	}

	/** Record ownership at write time. Legacy events with unknown tenant remain unscoped and hidden. */
	public String lineageRecord(String executionId, String flowId, String nodeId,
			String eventType, String detail, String tenant) {
		if (tenant == null || tenant.isBlank()) throw new IllegalArgumentException("租户不能为空");
		String id = newId();
		jdbc.update("insert into sp_lineage_event(id,execution_id,flow_id,node_id,event_type,detail,tenant_id,create_date)"
				+ " values(?,?,?,?,?,?,?,now())",
				id, trunc(executionId, 32), trunc(flowId, 64), trunc(nodeId, 64),
				trunc(eventType == null || eventType.isBlank() ? "EVENT" : eventType.trim(), 32),
				trunc(detail, 1024), tenant);
		return id;
	}

	private List<Map<String, Object>> lineageRows(String flowId, int limit, String tenant) {
		if (tenant == null || tenant.isBlank()) throw new IllegalArgumentException("租户不能为空");
		String sql = "select id,execution_id as executionId,flow_id as flowId,node_id as nodeId,"
				+ "event_type as eventType,detail,create_date as createDate from sp_lineage_event where tenant_id=?";
		return flowId == null || flowId.isBlank()
				? jdbc.queryForList(sql + " order by create_date desc limit ?", tenant, limit)
				: jdbc.queryForList(sql + " and flow_id=? order by create_date desc limit ?", tenant, flowId.trim(), limit);
	}

	List<Map<String, Object>> lineageList(String flowId, Integer limit) {
		return lineageList(flowId, limit, DEFAULT_TENANT);
	}

	public List<Map<String, Object>> lineageList(String flowId, Integer limit, String tenant) {
		return lineageRows(flowId, limit == null ? 100 : Math.max(1, Math.min(500, limit)), tenant);
	}

	String lineageExportCsv(String flowId) { return lineageExportCsv(flowId, DEFAULT_TENANT); }

	public String lineageExportCsv(String flowId, String tenant) {
		List<Map<String, Object>> rows = lineageRows(flowId, 10000, tenant);
		return toCsv(List.of("id", "executionId", "flowId", "nodeId", "eventType", "detail", "createDate"), rows);
	}

	// ---------- 数据质量评分 ----------

	/** 读执行记录的 quality_json + status 算 0~100 分、等级与修复建议；无记录抛 IllegalArgumentException。 */
	Map<String, Object> qualityScore(String executionId) { return qualityScoreInternal(executionId, null); }

	public Map<String, Object> qualityScore(String executionId, String tenant) {
		if (tenant == null || tenant.isBlank()) throw new IllegalArgumentException("租户不能为空");
		return qualityScoreInternal(executionId, tenant);
	}
	private Map<String, Object> qualityScoreInternal(String executionId, String tenant) {
		String sql = "select id,flow_id as flowId,flow_name as flowName,status,output_count as outputCount,"
				+ "error_message as errorMessage,quality_json as qualityJson,"
				+ "failure_category as failureCategory from sp_execution_record r where id=?";
		// Ownership must be provable from the flow or its retained trash record. Unsaved drafts
		// and permanently removed flows have no reliable tenant here: do not expose them.
		List<Map<String, Object>> rows = tenant == null
				? jdbc.queryForList(sql, executionId)
				: jdbc.queryForList(sql + " and (exists(select 1 from sp_flow f where f.id=r.flow_id and coalesce(f.tenant_id,'default')=?)"
						+ " or exists(select 1 from sp_flow_trash f where f.id=r.flow_id and f.tenant_id=?))", executionId, tenant, tenant);
		if (rows.isEmpty()) {
			throw new IllegalArgumentException("执行记录不存在或无权访问");
		}
		Map<String, Object> row = rows.get(0);
		Integer outputCount = row.get("outputCount") instanceof Number num ? num.intValue() : null;
		Map<String, Object> r = scoreQuality(str(row.get("status"), null),
				str(row.get("failureCategory"), null), outputCount, str(row.get("qualityJson"), null));
		r.put("executionId", row.get("id"));
		r.put("flowId", row.get("flowId"));
		r.put("flowName", row.get("flowName"));
		r.put("status", row.get("status"));
		r.put("outputCount", outputCount);
		r.put("failureCategory", row.get("failureCategory"));
		return r;
	}

	/**
	 * 纯逻辑评分（可独立测试）：满分 100，按状态、0 行、平均空值率（最多扣 30）、
	 * 重复率（最多扣 20）、无字段/无质量报告扣分，下限 0。
	 */
	static Map<String, Object> scoreQuality(String status, String failureCategory,
			Integer outputCount, String qualityJson) {
		List<String> suggestions = new ArrayList<>();
		int score = 100;
		String st = status == null ? "" : status.trim().toUpperCase(Locale.ROOT);
		switch (st) {
			case "SUCCESS" -> { }
			case "PARTIALLY_SUCCEEDED" -> {
				score -= 20;
				suggestions.add("本次仅部分成功：查看失败节点与 checkpoint，修复后可续跑补齐数据。");
			}
			case "FAILED" -> {
				score -= 40;
				suggestions.add(failureSuggestion(failureCategory));
			}
			case "RUNNING", "QUEUED", "PAUSED" -> {
				score -= 10;
				suggestions.add("执行尚未结束，质量分仅供参考，完成后重新评估。");
			}
			default -> {
				score -= 10;
				suggestions.add("执行状态异常（" + (st.isEmpty() ? "未知" : st) + "），请查看执行日志确认结果。");
			}
		}

		Integer rowCount = null;
		Integer fieldCount = null;
		double duplicateRate = 0;
		double avgEmptyRate = 0;
		boolean parsed = false;
		if (qualityJson != null && !qualityJson.isBlank()) {
			try {
				JSONObject q = JSONObject.parseObject(qualityJson);
				parsed = q != null;
				if (parsed) {
					rowCount = q.getInteger("rowCount");
					fieldCount = q.getInteger("fieldCount");
					duplicateRate = clamp01(q.getDoubleValue("duplicateRate"));
					JSONArray fields = q.getJSONArray("fields");
					if (fields != null && !fields.isEmpty()) {
						double sum = 0;
						List<String> highEmpty = new ArrayList<>();
						for (int i = 0; i < fields.size(); i++) {
							JSONObject f = fields.getJSONObject(i);
							double emptyRate = clamp01(f.getDoubleValue("emptyRate"));
							sum += emptyRate;
							if (emptyRate > 0.5) {
								highEmpty.add(f.getString("name") + "(" + Math.round(emptyRate * 100) + "%)");
							}
						}
						avgEmptyRate = sum / fields.size();
						if (!highEmpty.isEmpty()) {
							suggestions.add("字段空值率过高：" + String.join("、", highEmpty)
									+ "，请检查对应选择器/字段映射是否失效或源站结构已变化。");
						}
					}
				}
			} catch (Exception e) {
				parsed = false;
			}
		}
		if (!parsed) {
			score -= 10;
			suggestions.add("无可用数据质量报告（quality_json 为空或损坏），请确认执行已落质量快照后重新评估。");
		}
		int effectiveRows = rowCount != null ? rowCount : outputCount != null ? outputCount : 0;
		if (effectiveRows == 0 && !java.util.Set.of("RUNNING", "QUEUED", "PAUSED").contains(st)) {
			score -= 30;
			suggestions.add("本次产出 0 行：检查目标地址/接口是否可达、选择器是否命中、过滤条件是否过严，"
					+ "并确认源站当日确有数据（节假日等无数据场景可开启空结果容忍）。");
		}
		if (parsed && effectiveRows > 0 && (fieldCount == null || fieldCount == 0)) {
			score -= 10;
			suggestions.add("有数据行但无字段：检查输出节点的字段映射配置。");
		}
		if (avgEmptyRate > 0) {
			score -= (int) Math.round(avgEmptyRate * 30);
			if (avgEmptyRate > 0.3 && suggestions.stream().noneMatch(s -> s.contains("空值率过高"))) {
				suggestions.add("平均空值率偏高（" + Math.round(avgEmptyRate * 100)
						+ "%）：逐字段核对提取规则，必要时为缺失字段设置默认值。");
			}
		}
		if (duplicateRate > 0) {
			score -= (int) Math.round(duplicateRate * 20);
			if (duplicateRate > 0.2) {
				suggestions.add("重复率偏高（" + Math.round(duplicateRate * 100)
						+ "%）：建议加入去重节点或按业务键做幂等入库，并检查分页是否重复抓取。");
			}
		}
		score = Math.max(0, Math.min(100, score));
		if (suggestions.isEmpty()) {
			suggestions.add("数据质量良好，可保持当前配置并持续监控空值率与重复率。");
		}
		String grade;
		String gradeLabel;
		if (score >= 90) {
			grade = "A";
			gradeLabel = "优秀";
		} else if (score >= 75) {
			grade = "B";
			gradeLabel = "良好";
		} else if (score >= 60) {
			grade = "C";
			gradeLabel = "一般";
		} else if (score >= 40) {
			grade = "D";
			gradeLabel = "较差";
		} else {
			grade = "E";
			gradeLabel = "差";
		}
		Map<String, Object> r = new LinkedHashMap<>();
		r.put("score", score);
		r.put("grade", grade);
		r.put("gradeLabel", gradeLabel);
		r.put("level", gradeLabel);
		r.put("rowCount", rowCount);
		r.put("fieldCount", fieldCount);
		r.put("duplicateRate", round4(duplicateRate));
		r.put("avgEmptyRate", round4(avgEmptyRate));
		r.put("suggestions", suggestions);
		r.put("repairMode", "suggestion-only");
		r.put("autoRepairApplied", false);
		r.put("requiresHumanConfirmation", true);
		return r;
	}

	private static String failureSuggestion(String failureCategory) {
		String cat = failureCategory == null ? "" : failureCategory.trim().toUpperCase(Locale.ROOT);
		return switch (cat) {
			case FailureClassifier.LOGIN_EXPIRED ->
					"执行失败（登录失效）：更新登录态/Cookie 凭据后重试，并为凭据设置到期提醒。";
			case FailureClassifier.BLOCKED_RATE_LIMIT ->
					"执行失败（被封/限流）：降低请求频率、增加间隔或切换代理，避开验证码与频控。";
			case FailureClassifier.SELECTOR_BROKEN ->
					"执行失败（选择器失效）：源站结构可能已变化，用选择器测试工具重新定位元素。";
			case FailureClassifier.NETWORK ->
					"执行失败（网络）：检查目标站点连通性与超时设置，开启失败重试。";
			default -> "执行失败：查看错误信息与失败页面快照定位原因后重试。";
		};
	}

	// ---------- 审计导出 ----------

	public String auditExportCsv(String keyword) {
		String sql = "select id,username,action,target,detail,ip,create_date as createDate from sp_audit_log";
		List<Map<String, Object>> rows;
		if (keyword == null || keyword.isBlank()) {
			rows = jdbc.queryForList(sql + " order by create_date desc limit 10000");
		} else {
			String kw = "%" + keyword.trim() + "%";
			rows = jdbc.queryForList(sql + " where username like ? or action like ?"
					+ " or target like ? or detail like ? order by create_date desc limit 10000",
					kw, kw, kw, kw);
		}
		return toCsv(List.of("id", "username", "action", "target", "detail", "ip", "createDate"), rows);
	}

	// ---------- 工具 ----------

	/** CSV 生成：复用导出节点的转义（公式注入防护 + RFC4180 引号），行尾 CRLF。 */
	static String toCsv(List<String> headers, List<Map<String, Object>> rows) {
		StringBuilder sb = new StringBuilder();
		appendCsvLine(sb, headers.stream().map(h -> (Object) h).toList());
		for (Map<String, Object> row : rows) {
			List<Object> cells = new ArrayList<>(headers.size());
			for (String h : headers) {
				cells.add(row.get(h));
			}
			appendCsvLine(sb, cells);
		}
		return sb.toString();
	}

	private static void appendCsvLine(StringBuilder sb, List<Object> cells) {
		for (int i = 0; i < cells.size(); i++) {
			if (i > 0) {
				sb.append(',');
			}
			sb.append(csvCell(cells.get(i)));
		}
		sb.append("\r\n");
	}

	static String csvCell(Object value) {
		return ExportExecutor.escapeCsv(value == null ? "" : String.valueOf(value));
	}

	static Long toMillis(Object value) {
		if (value == null) {
			return null;
		}
		if (value instanceof Date date) {
			return date.getTime();
		}
		if (value instanceof LocalDateTime ldt) {
			return ldt.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
		}
		if (value instanceof Number num) {
			return num.longValue();
		}
		return null;
	}

	private static boolean isHttpUrl(String s) {
		String lower = s.toLowerCase(Locale.ROOT);
		return lower.startsWith("http://") || lower.startsWith("https://");
	}

	private static String newId() {
		return UUID.randomUUID().toString().replace("-", "");
	}

	private static String str(Object value, String fallback) {
		return value == null ? fallback : String.valueOf(value);
	}

	private static String trunc(String s, int max) {
		if (s == null) {
			return null;
		}
		return s.length() > max ? s.substring(0, max) : s;
	}

	private static double clamp01(double v) {
		return Math.max(0, Math.min(1, v));
	}

	private static double round4(double v) {
		return Math.round(v * 10000) / 10000.0;
	}

	/** 按负载排序的比较器（保留给调度扩展/测试复用）。 */
}
