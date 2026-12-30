package org.crawler.flow.core.job;

import org.quartz.CronScheduleBuilder;
import org.quartz.CronTrigger;
import org.quartz.JobBuilder;
import org.quartz.JobDetail;
import org.quartz.JobKey;
import org.quartz.Scheduler;
import org.quartz.SchedulerException;
import org.quartz.TriggerBuilder;
import org.quartz.TriggerKey;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.crawler.flow.core.model.CrawlerFlow;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * 爬虫定时执行管理
 * @author Administrator
 *
 */
@Component
public class CrawlerJobManager {

	private static Logger logger = LoggerFactory.getLogger(CrawlerJobManager.class);

	private final static String JOB_NAME = "CRAWLER_TASK_";

	public final static String JOB_PARAM_NAME = "CRAWLER_FLOW";

	@Autowired
	private CrawlerJob spioderJob;

	/**
	 * 调度器
	 */
	@Autowired
	private Scheduler scheduler;

	private JobKey getJobKey(String id){
		return JobKey.jobKey(JOB_NAME + id);
	}

	/**
	 * 获取定时任务触发器Cron
	 * @param id CronTrigger的ID
	 * @return CronTrigger触发器
	 */
	public CronTrigger getCronTrigger(String id) {
        try {
            return (CronTrigger) scheduler.getTrigger(getTriggerKey(id));
        } catch (SchedulerException e) {
			logger.error("获取CronTrigger出错",e);
            return null;
        }
    }

	private TriggerKey getTriggerKey(String id){
		return TriggerKey.triggerKey(JOB_NAME + id);
	}

	/**
	 * 新建定时任务
	 * @param crawlerFlow 爬虫流程图
	 * @return boolean true/false
	 */
	@org.springframework.beans.factory.annotation.Value("${crawler.job.timezone:}") private String timezone="";
    @Autowired(required=false) private org.crawler.flow.core.service.FlowScheduleService policies;
	@org.springframework.beans.factory.annotation.Value("${crawler.job.misfire-policy:skip}") private String misfirePolicy="skip";
	private CronScheduleBuilder schedule(CrawlerFlow flow){
        String cron=flow.getCron();
        var config=policies==null?java.util.Map.of():policies.options(flow.getId());
        String timezone=java.util.Objects.toString(config.get("timezone"),this.timezone);
        String misfirePolicy=java.util.Objects.toString(config.get("misfirePolicy"),this.misfirePolicy);
		CronScheduleBuilder b=CronScheduleBuilder.cronSchedule(cron).inTimeZone(java.util.TimeZone.getTimeZone(timezone.isBlank()?java.time.ZoneId.systemDefault():java.time.ZoneId.of(timezone)));
		return "fire-once".equals(misfirePolicy)?b.withMisfireHandlingInstructionFireAndProceed():b.withMisfireHandlingInstructionDoNothing();
	}
	public boolean addJob(CrawlerFlow crawlerFlow){
		try {
			JobDetail job = JobBuilder.newJob(CrawlerJob.class).withIdentity(getJobKey(crawlerFlow.getId())).build();
			job.getJobDataMap().put(JOB_PARAM_NAME, crawlerFlow);

			CronScheduleBuilder cronScheduleBuilder = schedule(crawlerFlow);

			CronTrigger trigger = TriggerBuilder.newTrigger().withIdentity(getTriggerKey(crawlerFlow.getId())).withSchedule(cronScheduleBuilder).build();

			scheduler.scheduleJob(job,trigger);

			return true;
		} catch (SchedulerException e) {
			logger.error("创建定时任务出错",e);
			return false;
		}
	}

	public boolean updateJob(CrawlerFlow crawlerFlow){
		try {
			if(getCronTrigger(crawlerFlow.getId()) != null){
				TriggerKey triggerKey = getTriggerKey(crawlerFlow.getId());
				CronScheduleBuilder cronScheduleBuilder = schedule(crawlerFlow);
				CronTrigger trigger = TriggerBuilder.newTrigger().withIdentity(getTriggerKey(crawlerFlow.getId())).withSchedule(cronScheduleBuilder).build();
				trigger.getJobDataMap().put(JOB_PARAM_NAME, crawlerFlow);
				scheduler.rescheduleJob(triggerKey, trigger);
			}
			return true;
		} catch (SchedulerException e) {
			logger.error("修改定时任务失败",e);
			return false;
		}
	}

	@Autowired private org.crawler.flow.core.service.ExecutionQueueService taskQueue;
	@Autowired private org.springframework.beans.factory.ObjectProvider<org.crawler.flow.core.service.CrawlerFlowService> flowService;
	public java.util.Map<String,Object> submit(String id){
		return taskQueue.submit(flowService.getObject().get(id), org.crawler.flow.core.model.ExecutionRecord.TRIGGER_MANUAL, null);
	}
	public void run(String id){ submit(id); }

	public boolean remove(String id){
		try {
			if (scheduler.checkExists(getJobKey(id)) && !scheduler.deleteJob(getJobKey(id))) return false;
			return true;
		} catch (SchedulerException e) {
			logger.error("删除定时任务失败",e);
			return false;
		}
	}

}
