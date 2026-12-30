package com.crawler.flow.controller;

import java.util.LinkedHashMap;
import java.util.Map;

import com.crawler.flow.core.service.AlertService;
import com.crawler.flow.core.service.DataSourceService;
import com.crawler.flow.core.service.ExecutionRecordService;
import com.crawler.flow.core.service.CrawlerFlowService;
import com.crawler.flow.model.JsonBean;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 仪表盘统计接口。
 *
 * GET /dashboard/stats -> JsonBean{data:{
 *   flowTotal, flowEnabled, dataSourceTotal,
 *   todayTotal, todaySuccess, todayFailed, todaySuccessRate(0~1, 无已完成记录时 null),
 *   last7Days: [{date,total,success,failed} x7，旧->今，零填充],
 *   recentExecutions: [最近10条 ExecutionRecord],
 *   failureTopFlows: [{flowId,flowName,failedCount} 最多5条],
 *   alerts: {openCount, todayCount}
 * }}
 */
@RestController
@RequestMapping("/dashboard")
public class DashboardController {

	private final CrawlerFlowService crawlerFlowService;
	private final DataSourceService dataSourceService;
	private final ExecutionRecordService executionRecordService;
	private final AlertService alertService;
    @org.springframework.beans.factory.annotation.Autowired private org.springframework.jdbc.core.JdbcTemplate jdbc;
    @org.springframework.beans.factory.annotation.Autowired private jakarta.servlet.http.HttpServletRequest request;

	public DashboardController(CrawlerFlowService crawlerFlowService,
			DataSourceService dataSourceService,
			ExecutionRecordService executionRecordService,
			AlertService alertService) {
		this.crawlerFlowService = crawlerFlowService;
		this.dataSourceService = dataSourceService;
		this.executionRecordService = executionRecordService;
		this.alertService = alertService;
	}

	@GetMapping("/stats")
	public JsonBean<Map<String, Object>> stats() {
		Map<String, Object> data = new LinkedHashMap<>();
		String tenant=CrawlerFlowController.tenant(request);
        data.put("flowTotal",jdbc.queryForObject("select count(*) from sp_flow where coalesce(tenant_id,'default')=?",Long.class,tenant));
        data.put("flowEnabled",jdbc.queryForObject("select count(*) from sp_flow where coalesce(tenant_id,'default')=? and enabled='1'",Long.class,tenant));

        data.put("dataSourceTotal", jdbc.queryForObject("select count(*) from sp_datasource d join sp_datasource_ownership o on d.id=o.datasource_id where o.tenant_id=?", Long.class,tenant));
        data.put("dataSourceScope","tenant");
		data.putAll(executionRecordService.dashboardStats(tenant));
		try {
			String scope="(exists(select 1 from sp_flow f where f.id=a.flow_id and coalesce(f.tenant_id,'default')=?) or exists(select 1 from sp_flow_trash t where t.id=a.flow_id and t.tenant_id=?) or (a.flow_id is null and coalesce(a.tenant_id,'default')=?))";
            java.time.ZoneId zone=java.time.ZoneId.systemDefault();
            java.sql.Timestamp today=java.sql.Timestamp.from(java.time.LocalDate.now(zone).atStartOfDay(zone).toInstant());
            java.sql.Timestamp tomorrow=java.sql.Timestamp.from(java.time.LocalDate.now(zone).plusDays(1).atStartOfDay(zone).toInstant());
            Map<String,Object> summary=new LinkedHashMap<>();
            summary.put("openCount",jdbc.queryForObject("select count(*) from sp_alert_record a where "+scope+" and a.status='OPEN'",Long.class,tenant,tenant,tenant));
            summary.put("todayCount",jdbc.queryForObject("select count(*) from sp_alert_record a where "+scope+" and a.create_date>=? and a.create_date<?",Long.class,tenant,tenant,tenant,today,tomorrow));
            summary.put("latest",jdbc.queryForList("select a.id,a.flow_name flowName,a.level,a.message,a.status,a.create_date createDate from sp_alert_record a where "+scope+" order by a.create_date desc limit 5",tenant,tenant,tenant));
            data.put("alerts",summary);
		} catch (Exception e) {
			// 告警表异常（如未建表）不拖垮仪表盘
			Map<String, Object> alerts = new LinkedHashMap<>();
			alerts.put("openCount", 0L);
			alerts.put("todayCount", 0L);
			data.put("alerts", alerts);
		}
		return new JsonBean<>(data);
	}
}
