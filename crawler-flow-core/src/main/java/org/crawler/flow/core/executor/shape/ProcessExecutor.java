package org.crawler.flow.core.executor.shape;

import java.util.Map;

import jakarta.transaction.Transactional;

import org.crawler.flow.context.CrawlerContext;
import org.crawler.flow.core.Crawler;
import org.crawler.flow.core.model.CrawlerFlow;
import org.crawler.flow.core.service.CrawlerFlowService;
import org.crawler.flow.core.utils.CrawlerFlowUtils;
import org.crawler.flow.executor.ShapeExecutor;
import org.crawler.flow.model.CrawlerNode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * 子流程执行器
 * @author Administrator
 *
 */
@Component
public class ProcessExecutor implements ShapeExecutor{
	
	public static final String FLOW_ID = "flowId";
	
	@Autowired
	private CrawlerFlowService crawlerFlowService;
	
	@Autowired
	private org.springframework.beans.factory.ObjectProvider<Crawler> crawlerProvider;
    @Autowired(required=false) private org.crawler.flow.core.service.FlowDataSourceBoundary sourceBoundary;
	
	@Override
	@Transactional
	public void execute(CrawlerNode node, CrawlerContext context, Map<String,Object> variables) {
		if (context.isDebugMode()) {
			// 调试隔离：子流程可包含写库/发送/导出等任意副作用，调试时只模拟不执行，
			// 也不借用正式 context 的线程池/输出/checkpoint 状态。
			variables.put("processResult", "[debug simulated: subflow not executed]");
			context.info("调试隔离：子流程未真实执行（模拟）flowId={}", node.getStringJsonValue("flowId"));
			return;
		}
		String flowId = node.getStringJsonValue("flowId");
        if(sourceBoundary!=null)sourceBoundary.requireChild(context,flowId);
		CrawlerFlow crawlerFlow = crawlerFlowService.get(flowId);
		if(crawlerFlow != null){
			context.debug("执行子流程:{}", crawlerFlow.getName());
			CrawlerNode root = CrawlerFlowUtils.loadXMLFromString(crawlerFlow.getXml());
			crawlerProvider.getObject().executeNode(context.getThreadPool(),null,root,context,variables);
		}else{
			context.debug("执行子流程:{}", flowId);
		}
		
	}

	@Override
	public String supportShape() {
		return "process";
	}

}
