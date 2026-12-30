package com.crawler.flow.controller;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;

import com.crawler.flow.core.service.PlatformService;
import com.crawler.flow.core.service.ExecutionQueueService;
import com.crawler.flow.core.service.CrawlerFlowService;
import com.crawler.flow.core.service.FlowTransferService;
import com.crawler.flow.core.service.WorkspacePolicy;
import com.crawler.flow.core.model.ExecutionRecord;
import com.crawler.flow.core.model.CrawlerFlow;
import com.crawler.flow.model.JsonBean;
import com.crawler.flow.security.AuthInterceptor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 平台化接口：租户 / 费用用量与配额 / 模板插件市场 / Worker 节点 / 推送设备 /
 * 数据血缘 / 数据质量评分 / 审计导出。tenant 与 username 从 session 取（无 session 时
 * tenant 默认 default、username 为空），写操作 viewer 由 AuthInterceptor 拦截，
 * 参数校验异常走 GlobalExceptionHandler 统一返回 JsonBean code=0。
 */
@RestController
@RequestMapping("/platform")
public class PlatformController {

	private final PlatformService platform;
	private final CrawlerFlowService flows;
	private final ExecutionQueueService queue;
	private final WorkspacePolicy policy;
	private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(PlatformController.class);
	@Value("${crawler.auth.enabled:true}") private boolean authEnabled = true;

	public PlatformController(PlatformService platform, CrawlerFlowService flows, ExecutionQueueService queue,
			WorkspacePolicy policy) {
		this.platform = platform;
		this.flows = flows;
		this.queue = queue;
		this.policy = policy;
	}

	// ---------- 租户 ----------

	@GetMapping("/tenants")
	public JsonBean<List<Map<String, Object>>> tenants(HttpServletRequest req) {
		return new JsonBean<>(platform.listTenants(systemAdmin(req) ? null : tenant(req)));
	}

	@PostMapping("/tenants")
	public JsonBean<Map<String, Object>> createTenant(@RequestBody Map<String, Object> body, HttpServletRequest req) {
		requireSystemAdmin(req);
		return new JsonBean<>(platform.createTenant(str(body, "code"), str(body, "name")));
	}

	/** 设置租户月度费用配额（元，0=不限）：{code, monthlyQuotaCny}。 */
	@PostMapping("/tenants/quota")
	public JsonBean<Map<String, Object>> setTenantQuota(@RequestBody Map<String, Object> body, HttpServletRequest req) {
		requireSystemAdmin(req);
		Object v = body == null ? null : body.get("monthlyQuotaCny");
		double quota;
		if (v instanceof Number num) {
			quota = num.doubleValue();
		} else if (v != null && !String.valueOf(v).isBlank()) {
			try {
				quota = Double.parseDouble(String.valueOf(v).trim());
			} catch (NumberFormatException e) {
				throw new IllegalArgumentException("monthlyQuotaCny 必须是金额数字: " + v);
			}
		} else {
			throw new IllegalArgumentException("monthlyQuotaCny 不能为空（0=不限）");
		}
		return new JsonBean<>(platform.setTenantQuota(str(body, "code"), quota));
	}

	// ---------- 费用 / 用量 ----------

	/** 各租户某月用量 + 估算费用（元）；month 缺省当月，格式 yyyy-MM。 */
	@GetMapping("/usage")
	public JsonBean<List<Map<String, Object>>> usage(
			@RequestParam(required = false) String month, HttpServletRequest req) {
		return new JsonBean<>(platform.usageList(month, systemAdmin(req) ? null : tenant(req)));
	}

	// ---------- 市场 ----------

	@GetMapping("/market")
	public JsonBean<List<Map<String, Object>>> marketList(
			@RequestParam(required = false) String type,
			@RequestParam(required = false) String keyword, HttpServletRequest req) {
		return new JsonBean<>(platform.marketList(type, keyword, tenant(req)));
	}

	@PostMapping("/market")
	public JsonBean<Map<String, Object>> marketPublish(@RequestBody Map<String, Object> body,
			HttpServletRequest req) {
		return new JsonBean<>(platform.marketPublish(body, tenant(req), username(req)));
	}

	@PostMapping("/market/{id}/install")
	public JsonBean<Map<String, Object>> marketInstall(@PathVariable String id, HttpServletRequest req) {
		return new JsonBean<>(platform.marketInstall(id, tenant(req)));
	}

	@DeleteMapping("/market/{id}")
	public JsonBean<Map<String, Object>> marketDelete(@PathVariable String id, HttpServletRequest req) {
		platform.marketDelete(id, tenant(req));
		return new JsonBean<>(Map.of("ok", true));
	}

	// ---------- Worker 节点 ----------

	@GetMapping("/workers")
	public JsonBean<List<Map<String, Object>>> workers(HttpServletRequest req) {
		return new JsonBean<>(platform.workerList(tenant(req)));
	}

	@PostMapping("/workers/register")
	public JsonBean<Map<String, Object>> workerRegister(@RequestBody Map<String, Object> body,
			HttpServletRequest req) {
		String tenant = tenant(req); // 租户只认 session，不接受前端传 tenantId 定归属
		return new JsonBean<>(platform.workerRegister(str(body, "name"), str(body, "endpoint"),
				capabilities(body.get("capabilities")), tenant));
	}

	@PostMapping("/workers/{id}/heartbeat")
	public JsonBean<Map<String, Object>> workerHeartbeat(@PathVariable String id,
			@RequestBody(required = false) Map<String, Object> body, HttpServletRequest req) {
		Integer loadPct = null;
		if (body != null) {
			Object v = body.get("loadPct") != null ? body.get("loadPct")
					: body.get("load_pct") != null ? body.get("load_pct") : body.get("load");
			if (v instanceof Number num) {
				loadPct = num.intValue();
			} else if (v != null) {
				try {
					loadPct = Integer.parseInt(String.valueOf(v).trim());
				} catch (NumberFormatException e) {
					throw new IllegalArgumentException("loadPct 必须是 0~100 的整数: " + v);
				}
			}
		}
		return new JsonBean<>(platform.workerHeartbeat(id, loadPct, tenant(req)));
	}

	/** Submit a real flow to the normal admission queue; registered nodes cannot be targeted. */
	@PostMapping("/workers/dispatch")
	public JsonBean<Map<String, Object>> workerDispatch(
			@RequestBody(required = false) Map<String, Object> body, HttpServletRequest req) {
		String flowId = body == null ? null : str(body, "flowId");
		String tenant = tenant(req);
		requireRun(req);
		if (body != null && (body.containsKey("workerId") || body.containsKey("endpoint")))
			throw new IllegalArgumentException("当前仅支持统一执行队列，尚不能指定远程节点");
		flows.assertTenant(flowId, tenant);
		CrawlerFlow flow = flows.get(flowId);
		if (flow == null || flow.getXml() == null) throw new IllegalArgumentException("流程不存在或无权访问");
		if (!platform.quotaCheck(tenant)) throw new IllegalArgumentException("当前租户月度估算用量已超配额");
		// The legacy form supplies only flowId. Apply the flow's default parameter schema;
		// flows with required inputs are explicitly rejected and can use 参数化运行 instead.
		Map<String, Object> params = FlowTransferService.applyParamSchema(
				FlowTransferService.parseParamSchema(flow.getXml()), Map.of());
		Map<String, Object> accepted = queue.submit(flow, ExecutionRecord.TRIGGER_MANUAL, null, params);
		Object id = accepted.get("executionId");
		if (!(id instanceof String executionId) || executionId.isBlank())
			throw new IllegalStateException("执行队列未返回受理编号，请检查任务中心");
		Map<String, Object> result = new LinkedHashMap<>(accepted);
		boolean reused = Boolean.TRUE.equals(accepted.get("reused"));
		result.put("flowId", flowId);
		result.put("dispatched", true); // accepted, not remote endpoint acknowledgement
		result.put("dispatchMode", "QUEUE");
		result.put("targetedWorker", false);
		result.put("durableWaiting", queue.durableWaiting());
		result.put("message", reused ? "已复用活动任务，未重复提交" : "统一执行队列已受理，未指定远程节点");
		result.put("accountingRecorded", false);
		if (!reused) {
			try {
				platform.recordAcceptedQueueDispatch(executionId, flowId, tenant);
				result.put("accountingRecorded", true);
			} catch (Exception e) {
				// The queue already accepted the task. Never invite a duplicate submission
				// merely because supplemental bookkeeping failed.
				log.warn("执行队列已受理 {}，派发统计记录失败", executionId, e);
				result.put("accountingWarning", "执行已受理，但派发统计未确认；请在任务中心查看，勿重复提交");
			}
		}
		return new JsonBean<>(result);
	}

	// ---------- 推送设备 ----------

	@GetMapping("/push/devices")
	public JsonBean<List<Map<String, Object>>> pushDevices(HttpServletRequest req) {
		return new JsonBean<>(platform.pushList(tenant(req), pushPrincipal(req)));
	}

	@PostMapping("/push/devices")
	public JsonBean<Map<String, Object>> pushRegister(@RequestBody Map<String, Object> body,
			HttpServletRequest req) {
		String user = pushPrincipal(req);
		// secret 为钉钉加签密钥（选填），不回显
		return new JsonBean<>(platform.pushRegister(user, str(body, "platform"),
				str(body, "endpoint"), str(body, "secret"), tenant(req)));
	}

	@PostMapping("/push/test")
	public JsonBean<List<Map<String, Object>>> pushTest(
			@RequestBody(required = false) Map<String, Object> body, HttpServletRequest req) {
		String title = body == null ? "测试推送" : str(body, "title");
		String text = body == null ? "" : str(body, "body");
		if (text == null) text = str(body, "content"); // 兼容工作台表单
		return new JsonBean<>(platform.pushDispatch(
				title == null || title.isBlank() ? "测试推送" : title, text == null ? "" : text,
				tenant(req), pushPrincipal(req)));
	}

	// ---------- 数据血缘 ----------

	@GetMapping("/lineage")
	public JsonBean<List<Map<String, Object>>> lineage(
			@RequestParam(required = false) String flowId,
			@RequestParam(required = false) Integer limit, HttpServletRequest req) {
		return new JsonBean<>(platform.lineageList(flowId, limit, tenant(req)));
	}

	@GetMapping("/lineage/export.csv")
	public ResponseEntity<byte[]> lineageExportCsv(@RequestParam(required = false) String flowId, HttpServletRequest req) {
		return DataExportController.download("\uFEFF" + platform.lineageExportCsv(flowId, tenant(req)),
				"lineage.csv", "text/csv;charset=UTF-8");
	}

	// ---------- 数据质量 / 审计导出 ----------

	@GetMapping("/quality/{executionId}")
	public JsonBean<Map<String, Object>> quality(@PathVariable String executionId, HttpServletRequest req) {
		return new JsonBean<>(platform.qualityScore(executionId, tenant(req)));
	}

	@GetMapping("/audit/export.csv")
	public ResponseEntity<byte[]> auditExportCsv(@RequestParam(required = false) String keyword, HttpServletRequest req) {
		requireSystemAdmin(req);
		return DataExportController.download("\uFEFF" + platform.auditExportCsv(keyword),
				"audit.csv", "text/csv;charset=UTF-8");
	}

	// ---------- 工具 ----------

	// Tenant admins manage their own resources; only the default-tenant admin may operate
	// system-wide tenant management and full audit history. In explicit local demo mode
	// there is no account boundary, but push devices still have a fixed local principal.
	private boolean systemAdmin(HttpServletRequest req) {
		if (!authEnabled) return true;
		HttpSession s = req.getSession(false);
		return s != null && !username(req).isBlank() && "admin".equals(s.getAttribute(AuthInterceptor.SESSION_ROLE))
				&& PlatformService.DEFAULT_TENANT.equals(s.getAttribute(AuthInterceptor.SESSION_TENANT));
	}
	private void requireRun(HttpServletRequest req) {
		if (!authEnabled) return;
		HttpSession s = req.getSession(false);
		if (s == null || username(req).isBlank()) throw new PlatformAccessDenied();
		String role = String.valueOf(s.getAttribute(AuthInterceptor.SESSION_ROLE));
		if (!"admin".equals(role) && (policy == null || !policy.grants(tenant(req), role).contains("run")))
			throw new PlatformAccessDenied();
	}
	private void requireSystemAdmin(HttpServletRequest req) {
		if (!systemAdmin(req)) throw new PlatformAccessDenied();
	}
	private String pushPrincipal(HttpServletRequest req) {
		if (!authEnabled) return "local-demo";
		String user = username(req);
		if (user.isBlank()) throw new PlatformAccessDenied();
		return user;
	}
	private static final class PlatformAccessDenied extends RuntimeException {}
	@ExceptionHandler(PlatformAccessDenied.class)
	public ResponseEntity<JsonBean<Object>> denied() {
		return ResponseEntity.status(HttpStatus.FORBIDDEN).body(new JsonBean<>(0, "当前账户无平台管理权限"));
	}

	static String tenant(HttpServletRequest req) {
		HttpSession s = req.getSession(false);
		Object t = s == null ? null : s.getAttribute(AuthInterceptor.SESSION_TENANT);
		return t == null || String.valueOf(t).isBlank()
				? PlatformService.DEFAULT_TENANT : String.valueOf(t);
	}

	static String username(HttpServletRequest req) {
		HttpSession s = req.getSession(false);
		Object u = s == null ? null : s.getAttribute(AuthInterceptor.SESSION_USER);
		return u == null ? "" : String.valueOf(u);
	}

	private static String str(Map<String, Object> body, String key) {
		if (body == null || body.get(key) == null) {
			return null;
		}
		return String.valueOf(body.get(key));
	}

	private static String capabilities(Object value) {
		if (value == null) {
			return "";
		}
		if (value instanceof List<?> list) {
			List<String> parts = new java.util.ArrayList<>();
			for (Object o : list) {
				if (o != null && !String.valueOf(o).isBlank()) {
					parts.add(String.valueOf(o).trim());
				}
			}
			return String.join(",", parts);
		}
		return String.valueOf(value);
	}
}
