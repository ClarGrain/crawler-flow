package org.crawler.flow.core.service;

import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.context.event.EventListener;
import org.springframework.boot.context.event.ApplicationReadyEvent;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.apache.commons.lang3.StringUtils;
import org.crawler.flow.core.model.ExportTask;
import org.crawler.flow.core.repository.ExportTaskRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 异步导出任务：提交后后台生成 CSV/JSON/JSONL 内容，完成后给签名下载链接（过期失效）。
 * 签名 = HMAC-SHA256(secret, taskId + "." + expiresEpochMs)，secret 走配置 crawler.export.sign-secret。
 */
@Service
public class ExportTaskService {

	private static final Logger log = LoggerFactory.getLogger(ExportTaskService.class);

	private final ExportTaskRepository repository;
	private final ExecutionOutputService outputService;
    @Autowired(required=false) private DataCenterService datasets;
    @Autowired(required=false) private JdbcTemplate jdbc;
    private final ExecutorService workers=new ThreadPoolExecutor(2,2,0L,TimeUnit.MILLISECONDS,
        new ArrayBlockingQueue<>(32),r->{Thread t=new Thread(r,"crawler-export");t.setDaemon(true);return t;},new ThreadPoolExecutor.AbortPolicy());
    @jakarta.annotation.PreDestroy public void close(){workers.shutdown();}
    @EventListener(ApplicationReadyEvent.class) public void recover(){
        if(jdbc==null)return;
        for(String id:jdbc.queryForList("select id from sp_export_task where status in ('PENDING','RUNNING') order by create_date limit 30",String.class))schedule(id);
    }
    private void schedule(String id){
        try{workers.execute(()->runTask(id));}
        catch(RejectedExecutionException full){repository.findById(id).ifPresent(task->{task.setStatus(ExportTask.FAILED);task.setErrorMessage("导出队列已满，请稍后重新提交");repository.save(task);});}
    }

	@Value("${crawler.export.sign-secret:web-crawler-flow-change-me}")
	private String signSecret;

	@Value("${crawler.export.link-expire-minutes:60}")
	private int linkExpireMinutes;

	public ExportTaskService(ExportTaskRepository repository, ExecutionOutputService outputService) {
		this.repository = repository;
		this.outputService = outputService;
	}

	@Transactional
	public Map<String, Object> submit(String executionId, String flowId, String format) {
		ExportTask task = new ExportTask();
		task.setId(UUID.randomUUID().toString().replace("-", ""));
		task.setExecutionId(StringUtils.trimToNull(executionId));
		task.setFlowId(StringUtils.trimToNull(flowId));
		String fmt = StringUtils.defaultIfBlank(format, "csv").trim().toLowerCase();
		if (!fmt.equals("csv") && !fmt.equals("json") && !fmt.equals("jsonl") && !fmt.equals("xlsx")) {
			fmt = "csv";
		}
		task.setFormat(fmt);
		task.setStatus(ExportTask.PENDING);
		Date now = new Date();
		task.setCreateDate(now);
		task.setUpdateDate(now);
		task.setExpiresAt(new Date(now.getTime() + Math.max(1, linkExpireMinutes) * 60000L));
		repository.save(task);
		String taskId = task.getId();
		if(TransactionSynchronizationManager.isActualTransactionActive()){
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){
                @Override public void afterCommit(){schedule(taskId);}
            });
        }else schedule(taskId);
		return view(task);
	}

	@Transactional
	public void runTask(String taskId) {
		ExportTask task = repository.findById(taskId).orElse(null);
		if (task == null) {
			return;
		}
		try {
			task.setStatus(ExportTask.RUNNING);
			task.setUpdateDate(new Date());
			repository.save(task);
            String content;
            if(datasets!=null && jdbc!=null){
                String tenant=tenantOf(task.getFlowId(),task.getExecutionId());
                var scope=jdbc.queryForList("select query_text,columns_json from sp_export_task_scope where task_id=? and tenant_id=?",taskId,tenant);
                String query=scope.isEmpty()?"":Objects.toString(scope.get(0).get("query_text"),"");
                ExportSelection selection=ExportSelection.read(scope.isEmpty()?null:scope.get(0).get("columns_json"));
                List<String> columns=datasets.exportColumns(tenant,task.getFlowId(),task.getExecutionId(),selection.columns());
                List<Map<String,Object>> rows=datasets.completeRows(tenant,task.getFlowId(),task.getExecutionId(),
                    query,selection.sort(),selection.desc());
                var selected=new ArrayList<Map<String,Object>>();
                for(var row:rows){var item=new LinkedHashMap<String,Object>();for(String field:columns)item.put(field,row.get(field));selected.add(item);}
                content=switch(task.getFormat()){
                    case "xlsx" -> Base64.getEncoder().encodeToString(DataCenterWorkbook.write(columns,selected));
                    case "json" -> com.alibaba.fastjson2.JSON.toJSONString(selected);
                    case "jsonl" -> String.join("\n",selected.stream().map(com.alibaba.fastjson2.JSON::toJSONString).toList());
                    default -> {
                        String csv=selected.isEmpty()
                            ?columns.stream().map(org.crawler.flow.core.executor.shape.ExportExecutor::escapeCsv).collect(java.util.stream.Collectors.joining(","))+(columns.isEmpty()?"":"\r\n")
                            :org.crawler.flow.core.executor.shape.ExportExecutor.toCsv(new ArrayList<Object>(selected));
                        yield "\uFEFF"+csv;
                    }
                };
                task.setRowCount(rows.size());
            }else{
                // Compatibility for isolated tests without the new dataset service.
                content=switch(task.getFormat()){
                    case "json" -> com.alibaba.fastjson2.JSON.toJSONString(outputService.query(task.getExecutionId(),task.getFlowId(),1,500).get("rows"));
                    case "jsonl" -> outputService.exportJsonl(task.getExecutionId(),task.getFlowId());
                    default -> "\uFEFF"+outputService.exportCsv(task.getExecutionId(),task.getFlowId());
                };
                task.setRowCount(outputService.count(task.getExecutionId(),task.getFlowId()));
            }
            task.setContent(content);
			task.setStatus(ExportTask.DONE);
		} catch (Exception e) {
			log.warn("异步导出任务 {} 失败: {}", taskId, e.getMessage());
			task.setStatus(ExportTask.FAILED);
			task.setErrorMessage(StringUtils.abbreviate(String.valueOf(e.getMessage()), 512));
		}
		task.setUpdateDate(new Date());
		repository.save(task);
	}

    public String tenantOf(String flow,String execution){
        if(jdbc==null)return "default";
        if((flow==null||flow.isBlank())&&execution!=null){
            var values=jdbc.queryForList("select flow_id from sp_execution_record where id=?",String.class,execution);
            if(values.isEmpty()||values.get(0)==null)throw new IllegalArgumentException("导出执行没有可验证的流程");
            flow=values.get(0);
        }
        if(flow==null||flow.isBlank())throw new IllegalArgumentException("请选择流程");
        var tenants=jdbc.queryForList("select coalesce(tenant_id,'default') from sp_flow where id=? union all select tenant_id from sp_flow_trash where id=?",String.class,flow,flow);
        if(tenants.isEmpty())throw new IllegalArgumentException("流程不存在");
        if(execution!=null&&!execution.isBlank()&&jdbc.queryForObject("select count(*) from sp_execution_record where id=? and flow_id=?",Long.class,execution,flow)!=1)throw new IllegalArgumentException("执行记录不属于所选流程");
        return tenants.get(0);
    }
    public void guard(String tenant,ExportTask task){
        if(task==null||!tenant.equals(tenantOf(task.getFlowId(),task.getExecutionId())))throw new IllegalArgumentException("导出任务不存在或无权访问");
    }
    // 无排序的旧任务使用列名数组。显式排序与所选列一起保存，重启后仍可复现导出顺序。
    record ExportSelection(List<String> columns,String sort,boolean desc) {
        static ExportSelection read(Object raw) {
            if (raw==null) return new ExportSelection(null,null,false);
            String json=raw.toString().trim();
            if (json.startsWith("[")) {
                return new ExportSelection(com.alibaba.fastjson2.JSON.parseArray(json,String.class),null,false);
            }
            var data=com.alibaba.fastjson2.JSON.parseObject(json);
            return new ExportSelection(data.getList("columns",String.class),data.getString("sort"),data.getBooleanValue("desc"));
        }
        String serialize(){
            if (StringUtils.isBlank(sort)) return columns==null?null:com.alibaba.fastjson2.JSON.toJSONString(columns);
            return com.alibaba.fastjson2.JSON.toJSONString(this);
        }
    }

    @Transactional
    public Map<String,Object> submitScoped(String tenant,String execution,String flow,String format,String query,List<String> columns){
        return submitScoped(tenant,execution,flow,format,query,columns,null,false);
    }
    @Transactional
    public Map<String,Object> submitScoped(String tenant,String execution,String flow,String format,String query,
                                            List<String> columns,String sort,boolean desc){
        if(sort!=null && sort.length()>500)throw new IllegalArgumentException("排序字段过长");
        if(!tenant.equals(tenantOf(flow,execution)))throw new IllegalArgumentException("流程不属于当前租户");
        if(flow==null||flow.isBlank())flow=jdbc.queryForObject("select flow_id from sp_execution_record where id=?",String.class,execution);
        if(query!=null&&query.length()>1000)throw new IllegalArgumentException("查询内容过长");
        if(columns!=null&&(columns.isEmpty()||columns.size()>500))throw new IllegalArgumentException("请选择 1–500 个导出字段");
        Map<String,Object> view=submit(execution,flow,format);
        if(jdbc!=null)jdbc.update("insert into sp_export_task_scope(task_id,tenant_id,query_text,columns_json) values(?,?,?,?)",view.get("id"),tenant,query,new ExportSelection(columns,sort,desc).serialize());
        return view;
    }
    public List<Map<String,Object>> history(String tenant,String flow){
        String filter=flow==null||flow.isBlank()?"":" and (t.flow_id=? or exists(select 1 from sp_execution_record x where x.id=t.execution_id and x.flow_id=?))";
        var args=new ArrayList<Object>(List.of(tenant,tenant));if(!filter.isEmpty()){args.add(flow);args.add(flow);}
        var ids=jdbc.queryForList("select t.id from sp_export_task t where (exists(select 1 from sp_flow f where f.id=t.flow_id and coalesce(f.tenant_id,'default')=?) or exists(select 1 from sp_flow_trash f where f.id=t.flow_id and f.tenant_id=?))"+filter+" order by t.create_date desc limit 200",String.class,args.toArray());
        return ids.stream().map(repository::findById).flatMap(Optional::stream).map(this::view).toList();
    }
	public ExportTask get(String id) {
		return repository.findById(id).orElse(null);
	}

	public Map<String, Object> view(ExportTask task) {
		Map<String, Object> view = new LinkedHashMap<>();
		view.put("id", task.getId());
		view.put("executionId", task.getExecutionId());
		view.put("flowId", task.getFlowId());
		view.put("format", task.getFormat());
		view.put("status", task.getStatus());
		view.put("rowCount", task.getRowCount());
		view.put("errorMessage", task.getErrorMessage());
		view.put("expiresAt", task.getExpiresAt());
		view.put("createDate", task.getCreateDate());
		if (ExportTask.DONE.equals(task.getStatus())) {
			long expires = task.getExpiresAt() == null ? 0 : task.getExpiresAt().getTime();
			view.put("downloadUrl", "/crawler/export-tasks/" + task.getId() + "/download?expires=" + expires
					+ "&sign=" + sign(task.getId(), expires));
		}
		return view;
	}

	/** 校验签名链接：未过期且签名匹配 */
	public boolean verify(String taskId, long expires, String sign) {
		if (expires < System.currentTimeMillis() || sign == null) {
			return false;
		}
		return sign(taskId, expires).equals(sign);
	}

	String sign(String taskId, long expires) {
		try {
			Mac mac = Mac.getInstance("HmacSHA256");
			mac.init(new SecretKeySpec(signSecret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
			byte[] digest = mac.doFinal((taskId + "." + expires).getBytes(StandardCharsets.UTF_8));
			StringBuilder sb = new StringBuilder();
			for (byte b : digest) {
				sb.append(String.format("%02x", b));
			}
			return sb.toString();
		} catch (Exception e) {
			throw new IllegalStateException(e);
		}
	}
}
