package com.crawler.flow.controller;

import java.util.Map;

import com.crawler.flow.core.Crawler;
import com.crawler.flow.core.model.ExecutionCheckpoint;
import com.crawler.flow.core.model.ExecutionRecord;
import com.crawler.flow.core.service.CheckpointService;
import com.crawler.flow.core.service.ExecutionOutputService;
import com.crawler.flow.core.service.ExecutionRecordService;
import com.crawler.flow.model.JsonBean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 执行历史 / 监控接口（站内失败记录与成功率统计的数据源，前端页面由前端侧接入）。
 *
 * GET /crawler/executions?page=1&limit=20&flowId=&status=SUCCESS|FAILED|RUNNING&triggerType=SCHEDULED|MANUAL|REST|TEST&days=7
 * GET /crawler/executions/failures?page=1&limit=20&flowId=&days=7     仅失败记录
 * GET /crawler/executions/{id}                                        单条详情（含 errorMessage）
 * GET /crawler/executions/stats?flowId=&days=7                        成功率统计（flowId 空时含 byFlow 明细）
 * 列表返回 Spring Page（content/totalElements/...），与 /crawler/list 一致。
 */
@RestController
@RequestMapping("/crawler/executions")
public class ExecutionRecordController {

	private final ExecutionRecordService executionRecordService;
	@Autowired private com.crawler.flow.core.service.ExecutionQueueService taskQueue;
	@Autowired private com.crawler.flow.core.service.CrawlerFlowService flowService;
	@Autowired private jakarta.servlet.http.HttpServletRequest request;
	@Autowired private com.crawler.flow.core.service.WorkspaceService workspace;
	private ExecutionRecord guard(String id){
		ExecutionRecord r=executionRecordService.get(id);
		if(r==null)throw new IllegalArgumentException("找不到执行记录");
		if("GET".equals(request.getMethod()) && r.getFlowId()!=null
				&& workspace.archived(CrawlerFlowController.tenant(request),r.getFlowId())) return r;
		if(r.getFlowId()!=null)flowService.assertTenant(r.getFlowId(),CrawlerFlowController.tenant(request));
		else if(!"default".equals(CrawlerFlowController.tenant(request)))throw new IllegalArgumentException("无法访问此记录");
        return r;
	}
	@GetMapping("/tasks") public JsonBean<Map<String,Object>> tasks(){
		return new JsonBean<>(taskQueue.snapshot(id->{try{flowService.assertTenant(id,CrawlerFlowController.tenant(request));return true;}catch(Exception e){return false;}}));
	}

	@Autowired(required = false)
	private CheckpointService checkpointService;

	@Autowired(required = false)
	private ExecutionOutputService outputService;

	@Autowired(required = false)
	private Crawler crawler;

	public ExecutionRecordController(ExecutionRecordService executionRecordService) {
		this.executionRecordService = executionRecordService;
	}

	@GetMapping
	public Page<ExecutionRecord> list(
			@RequestParam(name = "page", defaultValue = "1") Integer page,
			@RequestParam(name = "limit", defaultValue = "20") Integer size,
			@RequestParam(required = false) String flowId,
			@RequestParam(required = false) String status,
			@RequestParam(required = false) String triggerType,
			@RequestParam(required = false) Integer days,
			@RequestParam(required=false)String failureCategory,@RequestParam(required=false)String keyword,
			@RequestParam(required=false)String from,@RequestParam(required=false)String to) {
		java.time.LocalDate start = date(from, "from"), end = date(to, "to");
		if (start != null && end != null && start.isAfter(end))
			throw new IllegalArgumentException("开始日期 from 不能晚于结束日期 to，请使用 YYYY-MM-DD");
		return executionRecordService.filteredRange(CrawlerFlowController.tenant(request),flowId,status,triggerType,days,failureCategory,keyword,dateBoundary(start,false),dateBoundary(end,true),page,size,rangeLong("minDuration"),rangeLong("maxDuration"),rangeInt("minOutput"),rangeInt("maxOutput"));
	}

    private Long rangeLong(String key){String v=request.getParameter(key);try{return v==null||v.isBlank()?null:Long.valueOf(v);}catch(NumberFormatException e){throw new IllegalArgumentException("范围必须为整数");}}
    private Integer rangeInt(String key){Long v=rangeLong(key);if(v!=null&&(v<0||v>Integer.MAX_VALUE))throw new IllegalArgumentException("输出行数超出范围");return v==null?null:v.intValue();}

    @GetMapping("/{id}/progress")
    public JsonBean<Map<String,Object>> progress(@PathVariable String id){
        guard(id);
        Map<String,Object> data=new java.util.LinkedHashMap<>(crawler.executionProgress(id));
        ExecutionRecord record=executionRecordService.get(id);
        if(data.isEmpty()){
            data.put("state",record.getStatus());data.put("outputCount",record.getOutputCount()==null?0:record.getOutputCount());
            data.put("nodeTimings",record.getNodeTimingsJson()==null?java.util.List.of():com.alibaba.fastjson2.JSON.parse(record.getNodeTimingsJson()));
            data.put("preview",outputService.query(id,null,1,100,null,null).get("rows"));
        }
        data.put("executionId",id);data.put("previewLimit",100);
        return new JsonBean<>(data);
    }

    @org.springframework.beans.factory.annotation.Value("${crawler.auth.enabled:true}") private boolean authEnabled;
    private void requireBatchResume(){
        if(authEnabled&&(request.getSession(false)==null
            || !java.util.Set.of("admin","editor","operator").contains(java.util.Objects.toString(request.getSession(false).getAttribute(com.crawler.flow.security.AuthInterceptor.SESSION_ROLE),""))))
            throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.FORBIDDEN,"只读角色不能续跑");
    }

    private java.util.Set<?> batchIds(Map<String,Object> body){
        if(!(body.get("ids") instanceof java.util.List<?> ids)||ids.isEmpty()||ids.size()>500)
            throw new IllegalArgumentException("请选择1–500条执行记录");
        return new java.util.LinkedHashSet<>(ids);
    }

    /** Advisory, read-only preflight. Actual resume still atomically obtains a live checkpoint lease. */
    @PostMapping("/resume-selected/preflight")
    public JsonBean<?> resumeSelectedPreflight(@RequestBody Map<String,Object> body){
        requireBatchResume();
        var results=new java.util.ArrayList<Map<String,Object>>();
        for(Object item:batchIds(body)){
            String id=String.valueOf(item);
            ExecutionRecord record;
            try{
                record=guard(id);
            }catch(IllegalArgumentException denied){
                results.add(Map.of("id",id,"eligible",false,"message","找不到执行记录或无权访问"));
                continue;
            }
            String name=java.util.Objects.toString(record.getFlowName(),"");
            ExecutionCheckpoint checkpoint;
            try{
                checkpoint=checkpointService==null?null:checkpointService.getByExecution(id);
            }catch(RuntimeException unavailable){
                results.add(Map.of("id",id,"flowName",name,"eligible",false,"message","checkpoint 检查失败，请稍后刷新"));
                continue;
            }
            String message=checkpoint==null?"此执行记录没有可续跑的 checkpoint"
                :!ExecutionCheckpoint.STATUS_READY.equals(checkpoint.getStatus())?"checkpoint 已续跑过（状态 "+checkpoint.getStatus()+"）"
                :checkpoint.getLeaseUntil()!=null&&checkpoint.getLeaseUntil().after(new java.util.Date())
                    ?"checkpoint 正在被续跑，请稍后刷新":null;
            results.add(Map.of("id",id,"flowName",name,"eligible",message==null,"message",message==null?"可续跑（提交时重新核验）":message));
        }
        return new JsonBean<>(results);
    }

    @PostMapping("/resume-selected")
    public JsonBean<?> resumeSelected(@RequestBody Map<String,Object> body){
        requireBatchResume();
        String mode=java.util.Objects.toString(body.get("mode"),"from_failure");
        var results=new java.util.ArrayList<Map<String,Object>>();
        for(Object item:batchIds(body)){
            String id=String.valueOf(item);
            try{
                JsonBean<Map<String,Object>> reply=resume(id,Map.of("mode",mode));
                results.add(Map.of("id",id,"response",reply));
            }catch(RuntimeException e){results.add(Map.of("id",id,"error",java.util.Objects.toString(e.getMessage(),"续跑失败")));}
        }
        return new JsonBean<>(results);
    }

	private java.time.LocalDate date(String value, String field) {
		if (value == null || value.isBlank()) return null;
		try {
			// Limit input to four-digit calendar years before calculating query boundaries.
			if (!value.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")) throw new java.time.DateTimeException("format");
			java.time.LocalDate date = java.time.LocalDate.parse(value);
			if (date.getYear() < 1) throw new java.time.DateTimeException("year");
			return date;
		} catch (java.time.DateTimeException e) {
			throw new IllegalArgumentException(field + " 日期无效，请使用 YYYY-MM-DD（年份 0001–9999）");
		}
	}

    @org.springframework.beans.factory.annotation.Value("${crawler.business.timezone:Asia/Shanghai}")
    private String businessTimezone = "Asia/Shanghai";

	private java.util.Date dateBoundary(java.time.LocalDate date, boolean end) {
		if (date == null) return null;
		// MySQL DATETIME ends at year 9999. Its final day needs no upper bound.
		if (end && date.equals(java.time.LocalDate.of(9999, 12, 31))) return null;
		return java.util.Date.from((end ? date.plusDays(1) : date)
				.atStartOfDay(java.time.ZoneId.of(businessTimezone)).toInstant());
	}

	@GetMapping("/failures")
	public Page<ExecutionRecord> failures(
			@RequestParam(name = "page", defaultValue = "1") Integer page,
			@RequestParam(name = "limit", defaultValue = "20") Integer size,
			@RequestParam(required = false) String flowId,
			@RequestParam(required = false) Integer days) {
		return executionRecordService.failures(CrawlerFlowController.tenant(request),flowId,days,page,size);
	}

	@GetMapping("/stats")
	public JsonBean<Map<String, Object>> stats(
			@RequestParam(required = false) String flowId,
			@RequestParam(required = false) Integer days) {
		return new JsonBean<>(executionRecordService.stats(CrawlerFlowController.tenant(request),flowId,days));
	}

	@GetMapping("/{id}")
	public JsonBean<ExecutionRecord> get(@PathVariable String id) {
		guard(id);
		ExecutionRecord record = executionRecordService.get(id);
		if (record == null) {
			return new JsonBean<>(0, "找不到此执行记录");
		}
		executionRecordService.markCheckpoints(java.util.List.of(record));
		return new JsonBean<>(record);
	}

	/** 按执行记录查输出数据 JSON（游标分页 limit<=500，since 增量水位） */
	@GetMapping("/{id}/outputs")
	public JsonBean<Map<String, Object>> outputs(@PathVariable String id,
			@RequestParam(name = "page", defaultValue = "1") Integer page,
			@RequestParam(name = "limit", defaultValue = "100") Integer limit,
			@RequestParam(required = false) String cursor,
			@RequestParam(required = false) Long since) {
		guard(id);
		return new JsonBean<>(outputService.query(id, null, page, limit, cursor, since));
	}

    @Autowired private com.crawler.flow.core.service.ExecutionRequestService requestLogs;
    @GetMapping("/{id}/requests")
    public JsonBean<Map<String,Object>> requests(@PathVariable String id,
            @RequestParam(defaultValue="1") int page,@RequestParam(defaultValue="20") int limit){
        guard(id);
        return new JsonBean<>(requestLogs.list(CrawlerFlowController.tenant(request),id,page,limit));
    }
    @GetMapping("/{id}/requests/{requestId}")
    public JsonBean<Map<String,Object>> requestDetail(@PathVariable String id,@PathVariable String requestId){
        guard(id);
        return new JsonBean<>(requestLogs.detail(CrawlerFlowController.tenant(request),id,requestId));
    }

	/** 输出 CSV 下载（UTF-8 BOM 防 Excel 乱码） */
	@GetMapping("/{id}/outputs.csv")
	public ResponseEntity<byte[]> outputsCsv(@PathVariable String id) {
		guard(id);
		return DataExportController.download("\uFEFF" + outputService.exportCsv(id, null),
				"execution-" + id + "-outputs.csv", "text/csv;charset=UTF-8");
	}

	/** 输出 JSONL 下载 */
	@GetMapping("/{id}/outputs.jsonl")
	public ResponseEntity<byte[]> outputsJsonl(@PathVariable String id) {
		guard(id);
		return DataExportController.download(outputService.exportJsonl(id, null),
				"execution-" + id + "-outputs.jsonl", "application/x-ndjson;charset=UTF-8");
	}

	/** checkpoint 信息（游标/计数/失败队列/归因/快照） */
	@GetMapping("/{id}/checkpoint")
	public JsonBean<Map<String, Object>> checkpoint(@PathVariable String id) {
		guard(id);
		ExecutionCheckpoint checkpoint = checkpointService == null ? null : checkpointService.getByExecution(id);
		if (checkpoint == null) {
			return new JsonBean<>(0, "此执行记录没有 checkpoint");
		}
		return new JsonBean<>(checkpointService.view(checkpoint));
	}

	/**
	 * 断点续跑：POST {mode: from_failure|retry_failed_queue|restart}（默认 from_failure）。
	 * 租约防双跑：已有未过期租约时返回 code=0。
	 */
	@PostMapping("/{id}/resume")
	public JsonBean<Map<String, Object>> resume(@PathVariable String id,
			@RequestBody(required = false) Map<String, Object> body) {
		guard(id);
		ExecutionCheckpoint checkpoint = checkpointService == null ? null : checkpointService.getByExecution(id);
		if (checkpoint == null) {
			return new JsonBean<>(0, "此执行记录没有可续跑的 checkpoint");
		}
		if (!ExecutionCheckpoint.STATUS_READY.equals(checkpoint.getStatus())) {
			return new JsonBean<>(0, "checkpoint 已续跑过（状态 " + checkpoint.getStatus() + "）");
		}
        // Wait for execution admission before acquiring a checkpoint lease.
        String owner=java.util.UUID.randomUUID().toString();
        String mode=body==null||body.get("mode")==null?null:String.valueOf(body.get("mode"));
        Map<String,Object> result=crawler.resumeCheckpoint(checkpoint,mode,owner,null);
        if(Boolean.TRUE.equals(result.get("leaseUnavailable")))
            return new JsonBean<>(0,"checkpoint 正在被续跑或已失效，请刷新记录");
        return new JsonBean<>(result);
	}

	/** 运行中控制：暂停 */
	@PostMapping("/{id}/pause")
	public JsonBean<Boolean> pause(@PathVariable String id) {
		guard(id);
		boolean ok = taskQueue.pause(id);
		return new JsonBean<>(ok ? 1 : 0, ok ? "已暂停" : "执行不在运行中", ok);
	}

	/** 运行中控制：恢复（取消暂停） */
	@PostMapping("/{id}/unpause")
	public JsonBean<Boolean> unpause(@PathVariable String id) {
		guard(id);
		boolean ok = taskQueue.unpause(id);
		return new JsonBean<>(ok ? 1 : 0, ok ? "已恢复" : "执行不在运行中", ok);
	}

	/** 运行中控制：取消（停止后保存 checkpoint 可续跑） */
	@PostMapping("/{id}/cancel")
	public JsonBean<Boolean> cancel(@PathVariable String id) {
		guard(id);
		boolean ok = taskQueue.cancel(id);
		return new JsonBean<>(ok ? 1 : 0, ok ? "已发送取消" : "执行不在运行中", ok);
	}
}
