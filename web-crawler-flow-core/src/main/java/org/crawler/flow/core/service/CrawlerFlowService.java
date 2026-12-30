package org.crawler.flow.core.service;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import jakarta.annotation.PostConstruct;
import jakarta.transaction.Transactional;

import org.apache.commons.lang3.StringUtils;
import org.quartz.CronExpression;
import org.quartz.CronScheduleBuilder;
import org.quartz.CronTrigger;
import org.quartz.TriggerBuilder;
import org.quartz.TriggerUtils;
import org.quartz.spi.OperableTrigger;
import org.crawler.flow.core.job.CrawlerJobManager;
import org.crawler.flow.core.model.CrawlerFlow;
import org.crawler.flow.core.repository.CrawlerFlowRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Example;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;

/**
 * 爬虫流程执行服务
 * @author Administrator
 *
 */
@Service
public class CrawlerFlowService {
	
	@Autowired
	private CrawlerFlowRepository repository;
	
	@Autowired
	private CrawlerJobManager crawlerJobManager;
	
	@Autowired(required = false)
	private FlowVersionService flowVersionService;

	@Autowired(required = false)
	private FlowTransferService flowTransferService;
    @Autowired(required=false) private FlowDataSourceBoundary dataSourceBoundary;
	
	@PostConstruct
	private void initJobs(){
		CrawlerFlow crawlerFlow = new CrawlerFlow();
		crawlerFlow.setEnabled("1");
		List<CrawlerFlow> crawlerFlows = repository.findAll(Example.of(crawlerFlow));
		if(crawlerFlows != null){
			for (CrawlerFlow sf : crawlerFlows) {
				if(StringUtils.isNotEmpty(sf.getCron())){
					crawlerJobManager.addJob(sf);
				}
			}
		}
	}
	
	public Page<CrawlerFlow> findAll(Pageable pageable){
		return repository.findAll(pageable);
	}

	/** 列表查询：keyword 非空时按名称模糊搜索 */
	public Page<CrawlerFlow> findAll(Pageable pageable, String keyword){
		if(StringUtils.isBlank(keyword)){
			return repository.findAll(pageable);
		}
		return repository.findByNameContainingIgnoreCase(keyword.trim(), pageable);
	}

	/** 对外多租户列表：只看本租户（存量 null 归 default） */
	public Page<CrawlerFlow> findAll(Pageable pageable, String keyword, String tenantId){
		String tenant = StringUtils.isBlank(tenantId) ? "default" : tenantId.trim();
		return repository.findByTenant(tenant, keyword == null ? "" : keyword.trim(),
				org.springframework.data.domain.PageRequest.of(pageable.getPageNumber(), pageable.getPageSize()));
	}

	/** 越权拦截：流程不属于当前租户直接拒绝（对外标准） */
	public void assertTenant(String id, String tenantId){
		String tenant = StringUtils.isBlank(tenantId) ? "default" : tenantId.trim();
		if(StringUtils.isBlank(id) || repository.countInTenant(id, tenant) == 0){
			throw new IllegalArgumentException("流程不存在或无权访问: " + id);
		}
	}

	@Transactional
	public void assignTenant(String id, String tenantId){
        if(dataSourceBoundary!=null)dataSourceBoundary.validate(StringUtils.isBlank(tenantId)?"default":tenantId.trim(),get(id).getXml());
		repository.setTenant(id, StringUtils.isBlank(tenantId) ? "default" : tenantId.trim());
	}

	public long countAll(){
		return repository.count();
	}

	public long countEnabled(){
		return repository.countByEnabled("1");
	}

	/** 参数校验：name 非空；cron 非空时必须是合法 Quartz 表达式 */
	public static void validate(String name, String cron){
		if(StringUtils.isBlank(name)){
			throw new IllegalArgumentException("流程名称不能为空");
		}
		validateCron(cron);
	}

	public static void validateCron(String cron){
		if(StringUtils.isNotBlank(cron) && !CronExpression.isValidExpression(cron.trim())){
			throw new IllegalArgumentException("cron表达式不合法: " + cron);
		}
	}

	private CrawlerFlow requireFlow(String id){
		if(StringUtils.isBlank(id)){
			throw new IllegalArgumentException("流程id不能为空");
		}
		return repository.findById(id)
				.orElseThrow(() -> new IllegalArgumentException("流程不存在: " + id));
	}

	/** 复制流程：名称加「副本」，新 id，enabled=0（不自动调度），返回新流程 */
	@Transactional
	public CrawlerFlow copy(String id){
		CrawlerFlow source = requireFlow(id);
        if(dataSourceBoundary!=null)dataSourceBoundary.validate(dataSourceBoundary.tenantForFlow(id),source.getXml());
		CrawlerFlow copy = new CrawlerFlow();
		copy.setName(source.getName() + "副本");
		copy.setXml(source.getXml());
		copy.setCron(source.getCron());
		copy.setEnabled("0");
		copy.setCreateDate(new Date());
		copy.setExecuteCount(0);
		return repository.save(copy);
	}

	/** 导出流程 JSON（schemaVersion=2，只带 credentialRef，敏感明文清洗），可经 import 还原 */
	public Map<String, Object> exportFlow(String id){
		CrawlerFlow flow = requireFlow(id);
		if(flowTransferService != null){
			return flowTransferService.exportData(flow.getName(), flow.getCron(), flow.getXml());
		}
		Map<String, Object> data = new LinkedHashMap<>();
		data.put("schemaVersion", 2);
		data.put("name", flow.getName());
		data.put("cron", flow.getCron());
		data.put("xml", flow.getXml());
		return data;
	}

	/** 导入流程 JSON（name/cron/xml）创建新流程，enabled=0，返回新流程 */
	@Transactional
	public CrawlerFlow importFlow(String name, String cron, String xml){
        return importFlow(name,cron,xml,DataSourceExecutionScope.requestTenant());
    }
    @Transactional
    public CrawlerFlow importFlow(String name,String cron,String xml,String tenant){
        tenant=StringUtils.isBlank(tenant)?"default":tenant.trim();
        validate(name,cron);
        if(dataSourceBoundary!=null)dataSourceBoundary.validate(tenant,xml);
		CrawlerFlow flow = new CrawlerFlow();
		flow.setName(name.trim());
		flow.setCron(StringUtils.isBlank(cron) ? null : cron.trim());
		flow.setXml(xml);
		flow.setEnabled("0");
		flow.setCreateDate(new Date());
		flow.setExecuteCount(0);
		if(StringUtils.isNotEmpty(flow.getCron())){
			CronTrigger trigger = TriggerBuilder.newTrigger()
					.withIdentity("Caclulate Next Execute Date")
					.withSchedule(CronScheduleBuilder.cronSchedule(flow.getCron()))
					.build();
			flow.setNextExecuteTime(trigger.getStartTime());
		}
        CrawlerFlow saved=repository.save(flow);
        repository.setTenant(saved.getId(),StringUtils.isBlank(tenant)?"default":tenant.trim());
        return saved;
    }
	
	@Transactional
	public int executeCountIncrement(String id, Date lastExecuteTime, Date nextExecuteTime){
		if(nextExecuteTime == null){
			return repository.executeCountIncrement(id, lastExecuteTime);
		}
		return repository.executeCountIncrementAndExecuteTime(id, lastExecuteTime, nextExecuteTime);
		
	}
	
	/**
	 * 重置定时任务
	 * @param id 爬虫的ID
	 * @param cron 定时器
	 */
	@Transactional
	public void resetCornExpression(String id, String cron){
		validateCron(cron);
		CronTrigger trigger = TriggerBuilder.newTrigger()
				.withIdentity("Caclulate Next Execute Date")
				.withSchedule(CronScheduleBuilder.cronSchedule(cron))
				.build();
		repository.resetCornExpression(id, cron, trigger.getStartTime());
		crawlerJobManager.remove(id);
		CrawlerFlow crawlerFlow = get(id);
		if("1".equals(crawlerFlow.getEnabled()) && StringUtils.isNotEmpty(crawlerFlow.getCron())){
			crawlerJobManager.addJob(crawlerFlow);
		}
	}
	
	@Transactional
	public void save(CrawlerFlow crawlerFlow){
		save(crawlerFlow, null, null);
	}
	/** 保存并自动留版（remark 变更说明、operator 操作人，可为空） */
	@Transactional
	public void save(CrawlerFlow crawlerFlow, String remark, String operator){
		save(crawlerFlow, remark, operator, DataSourceExecutionScope.requestTenant());
	}
	@Transactional
	public void save(CrawlerFlow crawlerFlow, String remark, String operator, String tenantId){
        if(dataSourceBoundary!=null)dataSourceBoundary.validate(StringUtils.isBlank(tenantId)?"default":tenantId.trim(),crawlerFlow.getXml());
        validate(crawlerFlow.getName(), crawlerFlow.getCron());
		if(StringUtils.isNotEmpty(crawlerFlow.getCron())){
			CronTrigger trigger = TriggerBuilder.newTrigger()
							.withIdentity("Caclulate Next Execute Date")
							.withSchedule(CronScheduleBuilder.cronSchedule(crawlerFlow.getCron()))
							.build();
			crawlerFlow.setNextExecuteTime(trigger.getStartTime());
		}
		boolean isNew = StringUtils.isEmpty(crawlerFlow.getId());
		if(!isNew){	//修改：先验租户归属
			assertTenant(crawlerFlow.getId(), tenantId);
			repository.updateCrawlerFlow(crawlerFlow.getId(), crawlerFlow.getName(), crawlerFlow.getXml());
			crawlerJobManager.remove(crawlerFlow.getId());
			crawlerFlow = get(crawlerFlow.getId());
			if("1".equals(crawlerFlow.getEnabled()) && StringUtils.isNotEmpty(crawlerFlow.getCron())){
				crawlerJobManager.addJob(crawlerFlow);
			}
			
		}else{
			String id = UUID.randomUUID().toString().replace("-", "");
			repository.insertCrawlerFlow(id, crawlerFlow.getName(), crawlerFlow.getXml());
			crawlerFlow.setId(id);
		}
		if(isNew && StringUtils.isNotEmpty(crawlerFlow.getId())){
			try{ repository.setTenant(crawlerFlow.getId(),
					StringUtils.isBlank(tenantId) ? "default" : tenantId.trim()); }catch(Exception ignored){}
		}
		if(flowVersionService != null && StringUtils.isNotEmpty(crawlerFlow.getId())){
			try{ flowVersionService.record(crawlerFlow.getId(), crawlerFlow.getName(), crawlerFlow.getXml(),
					crawlerFlow.getCron(), remark, operator); }catch(Exception ignored){}
		}
	}
	@Transactional
	public void stop(String id){
		if (!crawlerJobManager.remove(id)) throw new IllegalStateException("停止调度失败，流程状态未修改");
		repository.resetCrawlerStatus(id,"0");
	}
	@Transactional
	public void start(String id){
		if (!crawlerJobManager.remove(id)) throw new IllegalStateException("清理旧调度失败，流程未启用");
		CrawlerFlow crawlerFlow = get(id);
		if (!crawlerJobManager.addJob(crawlerFlow)) throw new IllegalStateException("调度任务未创建，未启用流程");
		repository.resetCrawlerStatus(id,"1");
	}
	// 让排队记录先提交，再交给独立执行线程。
	public java.util.Map<String,Object> submit(String id){
        if(dataSourceBoundary!=null){var flow=get(id);dataSourceBoundary.validate(dataSourceBoundary.tenantForFlow(id),flow.getXml());}
        return crawlerJobManager.submit(id);
    }
	public void run(String id){
        submit(id);
	}
	
	@Transactional
	public void resetExecuteCount(String id){
		repository.resetExecuteCount(id);
	}
	public void remove(String id){
		repository.deleteById(id);
		crawlerJobManager.remove(id);
	}
	
	public CrawlerFlow get(String id){
		return repository.findById(id).orElseThrow(()->new IllegalArgumentException("找不到此流程"));
	}
	
	public List<CrawlerFlow> selectOtherFlows(String id){
		return repository.selectOtherFlows(id);
	}
	
	public List<CrawlerFlow> selectFlows(){
		return repository.selectFlows();
	}

    /**
     * 根据表达式获取最近几次运行时间
	 * @param cron 表达式
	 * @param numTimes 几次
	 * @return
     */
	public List<String> getRecentTriggerTime(String cron,int numTimes) {
		List<String> list = new ArrayList<String>();
		CronTrigger trigger = null;
		try {
			trigger = TriggerBuilder.newTrigger()
					.withSchedule(CronScheduleBuilder.cronSchedule(cron))
					.build();
		}catch (Exception e) {
			list.add("cron表达式 "+cron+" 有误：" + e.getCause());
			return list;
		}
		List<Date> dates = TriggerUtils.computeFireTimes((OperableTrigger) trigger, null, numTimes);
		SimpleDateFormat dateFormat = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss");
		for (Date date : dates) {
			list.add(dateFormat.format(date));
		}
		return list;
	}

}
