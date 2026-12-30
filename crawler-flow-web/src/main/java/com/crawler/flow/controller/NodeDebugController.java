package com.crawler.flow.controller;

import java.util.Map;

import com.crawler.flow.core.Crawler;
import com.crawler.flow.model.JsonBean;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 单节点调试（隔离执行：不落执行记录/输出/告警，去重只模拟）。
 * POST /crawler/debug/node {xml, nodeId, variables, inputMode: manual|empty|upstream_sample,
 *                          sampleLimit: 默认10上限100, debugId, timeoutMs: 可选调试超时}
 * 隔离：副作用节点（webhook/export/executeSql 写/process/file.write）只模拟，
 * 去重本地判重，不落执行记录/输出/告警/checkpoint，不改限速/代理轮换共享状态。
 * xml 可为未保存草稿。返回输入/输出变量、预览行+schema、耗时、日志、失败归因+建议、失败快照。
 * POST /crawler/debug/cancel/{debugId} 取消进行中的调试。
 */
@RestController
@RequestMapping("/crawler/debug")
public class NodeDebugController {

	private final Crawler crawler;
    @org.springframework.beans.factory.annotation.Autowired(required=false) private com.crawler.flow.core.service.FlowDataSourceBoundary sourceBoundary;
    @org.springframework.beans.factory.annotation.Autowired(required=false) private jakarta.servlet.http.HttpServletRequest request;
    private final java.util.concurrent.ConcurrentHashMap<String,String> owners=new java.util.concurrent.ConcurrentHashMap<>();
    private String owner(){
        var session=request==null?null:request.getSession(false);
        return CrawlerFlowController.tenant(request)+"/"+(session==null?"local":String.valueOf(session.getAttribute(com.crawler.flow.security.AuthInterceptor.SESSION_USER)));
    }

	public NodeDebugController(Crawler crawler) {
		this.crawler = crawler;
	}

	@PostMapping("/node")
	@SuppressWarnings("unchecked")
	public JsonBean<Map<String, Object>> debugNode(@RequestBody Map<String, Object> body) {
		String xml = body == null ? null : (String) body.get("xml");
		String nodeId = body == null ? null : String.valueOf(body.get("nodeId"));
		if (xml == null || xml.isBlank() || nodeId == null || "null".equals(nodeId)) {
			return new JsonBean<>(0, "xml 与 nodeId 必填");
		}
		Map<String, Object> variables = body.get("variables") instanceof Map<?, ?> map
				? (Map<String, Object>) map : null;
		String inputMode = body.get("inputMode") == null ? null : String.valueOf(body.get("inputMode"));
		Integer sampleLimit = body.get("sampleLimit") instanceof Number number ? number.intValue() : null;
		String debugId = body.get("debugId") == null ? java.util.UUID.randomUUID().toString() : String.valueOf(body.get("debugId"));
        if(!debugId.matches("[A-Za-z0-9_-]{1,128}"))throw new IllegalArgumentException("调试编号格式无效");
		Long timeoutMs = body.get("timeoutMs") instanceof Number number ? number.longValue() : null;
		String tenant=CrawlerFlowController.tenant(request);
        if(sourceBoundary!=null)sourceBoundary.validate(tenant,xml);
        String owner=owner();
        if(owners.putIfAbsent(debugId,owner)!=null)throw new IllegalArgumentException("同一调试编号仍在运行");
        try(var scope=com.crawler.flow.core.service.DataSourceExecutionScope.request(tenant)){
            return new JsonBean<>(crawler.debugNode(xml,nodeId,variables,inputMode,sampleLimit,debugId,timeoutMs));
        }finally{owners.remove(debugId,owner);}
	}

	@PostMapping("/cancel/{debugId}")
	public JsonBean<Boolean> cancel(@PathVariable String debugId) {
		if(!owner().equals(owners.get(debugId)))return new JsonBean<>(0,"调试不存在或不属于当前用户",false);
        boolean cancelled = crawler.cancelDebug(debugId);
		return new JsonBean<>(cancelled ? 1 : 0, cancelled ? "已发送取消" : "调试不存在或已结束", cancelled);
	}
}
