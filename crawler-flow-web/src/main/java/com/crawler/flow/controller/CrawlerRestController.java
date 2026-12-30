package com.crawler.flow.controller;

import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.crawler.flow.core.service.ExecutionQueueService;
import com.crawler.flow.core.service.FlowTransferService;
import com.crawler.flow.core.model.ExecutionRecord;
import com.crawler.flow.core.model.CrawlerFlow;
import com.crawler.flow.core.service.CrawlerFlowService;
import com.crawler.flow.model.JsonBean;
import com.crawler.flow.model.CrawlerOutput;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/rest")
public class CrawlerRestController {
	
	private static Logger logger = LoggerFactory.getLogger(CrawlerRestController.class);
	
	@Autowired
	private CrawlerFlowService crawlerFlowService;
	
	@Autowired
	private ExecutionQueueService queue;
	
	@RequestMapping("/run/{id}")
	public JsonBean<List<CrawlerOutput>> run(@PathVariable("id")String id,@RequestBody(required = false)Map<String,Object> params,jakarta.servlet.http.HttpServletRequest req){
        crawlerFlowService.assertTenant(id,CrawlerFlowController.tenant(req));
		CrawlerFlow flow = crawlerFlowService.get(id);
		if(flow == null){
			return new JsonBean<>(0, "找不到此爬虫信息");
		}
		List<CrawlerOutput> outputs = null;
		try{
			Map<String,Object> effectiveParams = FlowTransferService.applyParamSchema(
                FlowTransferService.parseParamSchema(flow.getXml()),params);
            // 无 schema 时保留旧 REST 的 null 参数语义。
            outputs = queue.runSync(flow,params == null && effectiveParams.isEmpty() ? null : effectiveParams,ExecutionRecord.TRIGGER_REST);
        } catch (com.crawler.flow.core.service.DataQualityAcceptanceService.QualityRejectedException rejected) {
            return new JsonBean<>(0,rejected.getMessage());
		}catch(IllegalArgumentException e){
            return new JsonBean<>(0, e.getMessage());
        }catch(Exception e){
			logger.error("执行爬虫失败",e);
			return new JsonBean<>(-1, "执行失败");
		}
		return new JsonBean<>(outputs);
	}
	
}
