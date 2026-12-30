package org.crawler.flow.controller;

import java.util.List;
import java.util.Map;

import org.crawler.flow.core.model.AlertRecord;
import org.crawler.flow.core.model.AlertRule;
import org.crawler.flow.core.service.AlertService;
import org.crawler.flow.model.JsonBean;
import org.springframework.data.domain.Page;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 告警中心接口（前端契约）：
 * GET  /alerts/rules        -> JsonBean<List<AlertRule>>
 * POST /alerts/rules/save   表单参数 id?,name,flowId,type,threshold,windowMinutes,
 *                           minSamples,webhookUrl,enabled,cooldownMinutes -> JsonBean<AlertRule>
 * POST /alerts/rules/remove?id=
 * GET  /alerts/records?page=1&limit=20&status=OPEN|ACK -> Page<AlertRecord>（createDate 倒序）
 * POST /alerts/records/ack?id= -> JsonBean<AlertRecord>
 * GET  /alerts/summary      -> JsonBean{openCount,todayCount,latest:[最多5条]}
 * Rule 字段: id,name,flowId(空=全部),type(FAILURE_RATE|CONSECUTIVE_FAILURES),
 *   threshold(double:失败率%或连续次数),windowMinutes,minSamples,webhookUrl,
 *   enabled('1'/'0'),cooldownMinutes,createDate
 * Record 字段: id,ruleId,ruleName,flowId,flowName,level(WARN|CRITICAL),message,
 *   status(OPEN|ACK),notified('1'/'0'),createDate
 * 写操作（save/remove/ack）viewer 只读角色不可调用（AuthInterceptor MUTATING）。
 */
@RestController
@RequestMapping("/alerts")
public class AlertController {

	private final AlertService alertService;
    @org.springframework.beans.factory.annotation.Autowired private jakarta.servlet.http.HttpServletRequest request;
    @org.springframework.beans.factory.annotation.Autowired private org.crawler.flow.core.service.CrawlerFlowService flows;
    private String tenant(){return CrawlerFlowController.tenant(request);}
    private void guardRule(String id){if(!alertService.ruleInTenant(alertService.rule(id),tenant()))throw new IllegalArgumentException("无权访问此告警规则");}
    private void guardRecord(String id){var r=alertService.record(id);if(r.getFlowId()!=null)flows.assertTenant(r.getFlowId(),tenant());else if(!java.util.Objects.toString(r.getTenantId(),"default").equals(tenant()))throw new IllegalArgumentException("无权访问此记录");}
    @GetMapping("/records/delivery") public JsonBean<Map<String,Object>> delivery(@RequestParam String id){guardRecord(id);return new JsonBean<>(alertService.delivery(id));}
    @PostMapping("/records/resend") public JsonBean<Void> resend(@RequestParam String id){guardRecord(id);alertService.resend(id);return new JsonBean<>(null);}
    @PostMapping("/records/resolve") public JsonBean<AlertRecord> resolve(@RequestParam String id,@RequestParam String note){guardRecord(id);Object user=request.getSession().getAttribute(org.crawler.flow.security.AuthInterceptor.SESSION_USER);return new JsonBean<>(alertService.resolve(id,note,String.valueOf(user)));}

	public AlertController(AlertService alertService) {
		this.alertService = alertService;
	}

	@GetMapping("/rules")
	public JsonBean<List<AlertRule>> rules() {
		return new JsonBean<>(alertService.listRules(tenant()));
	}

	@org.springframework.transaction.annotation.Transactional
	@PostMapping("/rules/save")
	public JsonBean<AlertRule> saveRule(
			@RequestParam(required = false) String id,
			@RequestParam(required = false) String name,
			@RequestParam(required = false) String flowId,
			@RequestParam(required = false) String type,
			@RequestParam(required = false) Double threshold,
			@RequestParam(required = false) Integer windowMinutes,
			@RequestParam(required = false) Integer minSamples,
			@RequestParam(required = false) String webhookUrl,
			@RequestParam(required = false) String enabled,
			@RequestParam(required = false) Integer cooldownMinutes) {
		try {
            if(id!=null&&!id.isBlank())guardRule(id);
            if(flowId!=null&&!flowId.isBlank())flows.assertTenant(flowId,tenant());
            return new JsonBean<>(alertService.scopeRule(alertService.saveRule(id,name,flowId,type,threshold,windowMinutes,minSamples,webhookUrl,enabled,cooldownMinutes),tenant()));
		} catch (IllegalArgumentException e) {
			return new JsonBean<>(0, e.getMessage());
		}
	}

	@PostMapping("/rules/remove")
	public JsonBean<Void> removeRule(@RequestParam String id) {
		guardRule(id);
		alertService.removeRule(id);
		return new JsonBean<>(null);
	}

	@GetMapping("/records")
	public Page<AlertRecord> records(
			@RequestParam(name = "page", defaultValue = "1") Integer page,
			@RequestParam(name = "limit", defaultValue = "20") Integer limit,
			@RequestParam(required = false) String status) {
		return alertService.listRecords(tenant(),status, page, limit);
	}

	@PostMapping("/records/ack")
	public JsonBean<AlertRecord> ackRecord(@RequestParam String id) {
		guardRecord(id);
		AlertRecord record = alertService.ackRecord(id);
		if (record == null) {
			return new JsonBean<>(0, "找不到此告警记录");
		}
		return new JsonBean<>(record);
	}

	@GetMapping("/summary")
	public JsonBean<Map<String, Object>> summary() {
		return new JsonBean<>(alertService.summary(tenant()));
	}
}
