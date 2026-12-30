package com.crawler.flow.core.job;

import java.util.Date;

import org.apache.commons.lang3.time.DateFormatUtils;
import org.quartz.JobDataMap;
import org.quartz.JobExecutionContext;
import org.quartz.JobExecutionException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.crawler.flow.core.Crawler;
import com.crawler.flow.core.model.ExecutionRecord;
import com.crawler.flow.core.model.CrawlerFlow;
import com.crawler.flow.core.service.CrawlerFlowService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.quartz.QuartzJobBean;
import org.springframework.stereotype.Component;

/**
 * 爬虫定时执行
 * @author Administrator
 *
 */
@Component
@org.quartz.DisallowConcurrentExecution
public class CrawlerJob extends QuartzJobBean{
	@Autowired private com.crawler.flow.core.service.ExecutionQueueService taskQueue;
    @Autowired(required=false) private com.crawler.flow.core.service.FlowScheduleService policies;
	
	private static Logger logger = LoggerFactory.getLogger(CrawlerJob.class);
	
	private static org.springframework.beans.factory.ObjectProvider<Crawler> crawlerProvider;
	
	private static org.springframework.beans.factory.ObjectProvider<CrawlerFlowService> crawlerFlowServiceProvider;
	
	@Value("${crawler.job.enable:true}")
	private boolean crawlerJobEnable;

	@Override
	protected void executeInternal(JobExecutionContext context) throws JobExecutionException {
		if(!crawlerJobEnable){
			return;
		}
		JobDataMap dataMap = context.getMergedJobDataMap();
        CrawlerFlow scheduled=(CrawlerFlow)dataMap.get(CrawlerJobManager.JOB_PARAM_NAME);
        if(scheduled==null||scheduled.getId()==null)return;
        CrawlerFlow current;
        try{
            // JobDataMap only identifies the flow. Always use the latest saved or rolled-back XML.
            current=crawlerFlowServiceProvider.getObject().get(scheduled.getId());
        }catch(IllegalArgumentException removed){
            logger.info("跳过已移除的调度流程 {}",scheduled.getId());
            return;
        }
        if(!"1".equals(current.getEnabled()))return;
        if(policies!=null&&!policies.allowed(current.getId(),new Date()))return;
        taskQueue.submit(current,ExecutionRecord.TRIGGER_SCHEDULED,context.getNextFireTime());
	}
	
	public void run(String id){
		run(crawlerFlowServiceProvider.getObject().get(id),null,ExecutionRecord.TRIGGER_MANUAL);
	}
	
	public void run(CrawlerFlow crawlerFlow,Date nextExecuteTime,String triggerType){
		Date now = new Date();
		try {
			logger.info("开始执行任务{}",crawlerFlow.getName());
			crawlerProvider.getObject().run(crawlerFlow,new java.util.HashMap<>(),triggerType);
			logger.info("执行任务{}完毕，下次执行时间：{}",crawlerFlow.getName(),nextExecuteTime == null ? null: DateFormatUtils.format(nextExecuteTime, "yyyy-MM-dd HH:mm:ss"));
		} catch (Exception e) {
			logger.error("执行任务{}出错",crawlerFlow.getName(),e);
		}
		crawlerFlowServiceProvider.getObject().executeCountIncrement(crawlerFlow.getId(), now, nextExecuteTime);
	}

	@Autowired
	public void setCrawler(org.springframework.beans.factory.ObjectProvider<Crawler> crawlerProvider) {
		CrawlerJob.crawlerProvider = crawlerProvider;
	}

	@Autowired
	public void setCrawlerFlowService(org.springframework.beans.factory.ObjectProvider<CrawlerFlowService> crawlerFlowServiceProvider) {
		CrawlerJob.crawlerFlowServiceProvider = crawlerFlowServiceProvider;
	}

}
