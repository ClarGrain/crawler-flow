package com.crawler.flow.controller;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import com.crawler.flow.core.model.ExportTask;
import com.crawler.flow.core.service.ApiKeyService;
import com.crawler.flow.core.service.ExecutionOutputService;
import com.crawler.flow.core.service.ExportTaskService;
import com.crawler.flow.model.JsonBean;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 数据出口 + API Key 管理 + 异步导出任务。
 * 按流程查输出：GET /crawler/flows/{flowId}/outputs?cursor=&limit=<=500&since=水位毫秒
 *   增量协议：带 since 首拉（服务端以开始时刻冻结快照上界 snapshotUntil，
 *   只返回 [since, snapshotUntil) 窗口）-> 沿 nextCursor 拉完（上界冻结在游标内，
 *   并发写入不进本次、也不被水位越过）-> 用末页 nextWatermark 作下次 since；
 *   中间页 nextWatermark 不推进。
 *               GET /crawler/flows/{flowId}/outputs.csv | .jsonl
 * API Key（只读，管理需登录）：POST /crawler/api-keys {name,rateLimitPerMin} 明文只返回一次；
 *   GET /crawler/api-keys；POST /crawler/api-keys/{id}/disable|enable|rotate
 *   数据接口可用请求头 X-API-Key 只读访问（限速 429，记审计）。
 * 异步导出：POST /crawler/export-tasks {executionId,flowId,format:csv|json|jsonl}
 *   GET /crawler/export-tasks/{id} 状态+签名下载链接；GET .../download?expires=&sign= 过期失效。
 */
@RestController
@RequestMapping("/crawler")
public class DataExportController {

	private final ExecutionOutputService outputService;
    @org.springframework.beans.factory.annotation.Autowired private jakarta.servlet.http.HttpServletRequest request;
    @org.springframework.beans.factory.annotation.Autowired private com.crawler.flow.core.service.DataCenterService datasets;
    private String tenant(){return CrawlerFlowController.tenant(request);}
    private void guardFlow(String flow){if(!tenant().equals(exportTaskService.tenantOf(flow,null)))throw new IllegalArgumentException("流程不存在或无权导出");}
	private final ApiKeyService apiKeyService;
	private final ExportTaskService exportTaskService;

	public DataExportController(ExecutionOutputService outputService, ApiKeyService apiKeyService,
			ExportTaskService exportTaskService) {
		this.outputService = outputService;
		this.apiKeyService = apiKeyService;
		this.exportTaskService = exportTaskService;
	}

	@GetMapping("/flows/{flowId}/outputs")
	public JsonBean<Map<String, Object>> flowOutputs(@PathVariable String flowId,
			@RequestParam(name = "page", defaultValue = "1") Integer page,
			@RequestParam(name = "limit", defaultValue = "100") Integer limit,
			@RequestParam(required = false) String cursor,
			@RequestParam(required = false) Long since) {
		guardFlow(flowId);
		return new JsonBean<>(outputService.query(null, flowId, page, limit, cursor, since));
	}

	@GetMapping("/flows/{flowId}/outputs.csv")
	public ResponseEntity<byte[]> flowOutputsCsv(@PathVariable String flowId) {
		guardFlow(flowId);
        var rows=datasets.completeRows(tenant(),flowId,null,"");
        return download("\uFEFF" + com.crawler.flow.core.executor.shape.ExportExecutor.toCsv(new java.util.ArrayList<Object>(rows)),
				"flow-" + flowId + "-outputs.csv", "text/csv;charset=UTF-8");
	}

	@GetMapping("/flows/{flowId}/outputs.jsonl")
	public ResponseEntity<byte[]> flowOutputsJsonl(@PathVariable String flowId) {
		guardFlow(flowId);
        var rows=datasets.completeRows(tenant(),flowId,null,"");
        return download(String.join("\n",rows.stream().map(com.alibaba.fastjson2.JSON::toJSONString).toList()),
				"flow-" + flowId + "-outputs.jsonl", "application/x-ndjson;charset=UTF-8");
	}

	@PostMapping("/api-keys")
	public JsonBean<Map<String, Object>> createApiKey(@RequestBody(required = false) Map<String, Object> body) {
		String name = body == null || body.get("name") == null ? null : String.valueOf(body.get("name"));
		Integer rate = body != null && body.get("rateLimitPerMin") instanceof Number number
				? number.intValue() : null;
		return new JsonBean<>(apiKeyService.create(tenant(),name, rate));
	}

	@GetMapping("/api-keys")
	public JsonBean<List<Map<String, Object>>> listApiKeys() {
		return new JsonBean<>(apiKeyService.list(tenant()));
	}

	@PostMapping("/api-keys/{id}/disable")
	public JsonBean<Boolean> disableApiKey(@PathVariable String id) {
		boolean ok = apiKeyService.setEnabled(tenant(),id, false);
		return new JsonBean<>(ok ? 1 : 0, ok ? "已禁用" : "找不到此 API Key", ok);
	}

	@PostMapping("/api-keys/{id}/enable")
	public JsonBean<Boolean> enableApiKey(@PathVariable String id) {
		boolean ok = apiKeyService.setEnabled(tenant(),id, true);
		return new JsonBean<>(ok ? 1 : 0, ok ? "已启用" : "找不到此 API Key", ok);
	}

	@PostMapping("/api-keys/{id}/rotate")
	public JsonBean<Map<String, Object>> rotateApiKey(@PathVariable String id) {
		Map<String, Object> result = apiKeyService.rotate(tenant(),id);
		return result == null ? new JsonBean<>(0, "找不到此 API Key") : new JsonBean<>(result);
	}

	@PostMapping("/export-tasks")
	public JsonBean<Map<String, Object>> submitExportTask(@RequestBody Map<String, Object> body) {
		String executionId = body == null || body.get("executionId") == null ? null
				: String.valueOf(body.get("executionId"));
		String flowId = body == null || body.get("flowId") == null ? null : String.valueOf(body.get("flowId"));
		String format = body == null || body.get("format") == null ? "csv" : String.valueOf(body.get("format"));
		if (executionId == null && flowId == null) {
			return new JsonBean<>(0, "executionId 与 flowId 至少给一个");
		}
		String query=body.get("q")==null?"":String.valueOf(body.get("q"));
        List<String> columns=body.get("columns") instanceof List<?> list?list.stream().map(String::valueOf).toList():null;
        String sort=body.get("sort")==null?null:body.get("sort").toString();
        boolean desc=Boolean.TRUE.equals(body.get("desc"));
        return new JsonBean<>(exportTaskService.submitScoped(tenant(),executionId,flowId,format,query,columns,sort,desc));
	}

    @GetMapping("/export-tasks")
    public JsonBean<?> exportHistory(@RequestParam(required=false)String flowId){
        if(flowId!=null&&!flowId.isBlank())guardFlow(flowId);
        return new JsonBean<>(exportTaskService.history(tenant(),flowId));
    }

	@GetMapping("/export-tasks/{id}")
	public JsonBean<Map<String, Object>> exportTask(@PathVariable String id) {
		ExportTask task = exportTaskService.get(id);
		if(task==null)return new JsonBean<>(0,"找不到此导出任务");
        exportTaskService.guard(tenant(),task);
        return new JsonBean<>(exportTaskService.view(task));
	}

	@GetMapping("/export-tasks/{id}/download")
	public ResponseEntity<byte[]> downloadExportTask(@PathVariable String id,
			@RequestParam long expires, @RequestParam String sign) {
		if (!exportTaskService.verify(id, expires, sign)) {
			return ResponseEntity.status(403).body("签名无效或链接已过期".getBytes(StandardCharsets.UTF_8));
		}
		ExportTask task = exportTaskService.get(id);
		if (task == null || !ExportTask.DONE.equals(task.getStatus()) || task.getContent() == null) {
			return ResponseEntity.status(404).body("导出任务未完成或不存在".getBytes(StandardCharsets.UTF_8));
		}
		String filename = "export-" + id + "." + task.getFormat();
        if("xlsx".equals(task.getFormat())){
            return ResponseEntity.ok().header("Content-Disposition","attachment; filename=\""+filename+"\"")
                .contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .body(java.util.Base64.getDecoder().decode(task.getContent()));
        }
		String contentType = "csv".equals(task.getFormat()) ? "text/csv;charset=UTF-8"
				: "jsonl".equals(task.getFormat()) ? "application/x-ndjson;charset=UTF-8"
						: "application/json;charset=UTF-8";
		return download(task.getContent(), filename, contentType);
	}

	static ResponseEntity<byte[]> download(String content, String filename, String contentType) {
		HttpHeaders headers = new HttpHeaders();
		headers.setContentType(MediaType.parseMediaType(contentType));
		headers.setContentDisposition(ContentDisposition.attachment().filename(filename, StandardCharsets.UTF_8).build());
		return ResponseEntity.ok().headers(headers).body(content.getBytes(StandardCharsets.UTF_8));
	}
}
