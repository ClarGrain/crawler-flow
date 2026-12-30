package com.crawler.flow.core.model;

import java.util.Date;

import jakarta.persistence.Entity;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Id;
import jakarta.persistence.Column;
import jakarta.persistence.Lob;
import jakarta.persistence.Table;


/**
 * 爬虫持久化实体类
 * @author Administrator
 *
 */
@Entity
@Table(name = "sp_flow")
public class CrawlerFlow {
	
	@Id
	private String id;

	@PrePersist
	private void assignId() {
		if (id == null || id.isBlank()) id = java.util.UUID.randomUUID().toString().replace("-", "");
	}
	
	/**
	 * 定时任务表达式
	 */
	private String cron;
	
	private String name;
	
	/**
	 * xml流程图
	 */
	@Lob
	@Column(columnDefinition = "longtext")
	private String xml;
	
	private String enabled;
	
	private Date createDate;
	
	private Date lastExecuteTime;
	
	private Date nextExecuteTime;
	
	/**
	 * 定时执行的执行次数
	 */
	private Integer executeCount;

	/** 所属租户（多租户隔离，默认 default）。不映射 JPA 列：启动期流程加载早于
	 * SchemaInitializer 补列，映射 tenant_id 会让存量库冷启动因缺列崩溃；
	 * DB 列由 SchemaInitializer 维护，租户归属经 JDBC 读写。 */
	@jakarta.persistence.Transient
	private String tenantId = "default";
	
	
	public CrawlerFlow() {
		super();
	}

	public CrawlerFlow(String id, String name) {
		super();
		this.id = id;
		this.name = name;
	}

	public String getId() {
		return id;
	}

	public void setId(String id) {
		this.id = id;
	}

	public String getName() {
		return name;
	}

	public void setName(String name) {
		this.name = name;
	}

	public String getXml() {
		return xml;
	}

	public void setXml(String xml) {
		this.xml = xml;
	}

	public String getCron() {
		return cron;
	}

	public void setCron(String cron) {
		this.cron = cron;
	}

	public String getEnabled() {
		return enabled;
	}

	public void setEnabled(String enabled) {
		this.enabled = enabled;
	}

	public Date getCreateDate() {
		return createDate;
	}

	public void setCreateDate(Date createDate) {
		this.createDate = createDate;
	}

	public Date getLastExecuteTime() {
		return lastExecuteTime;
	}

	public void setLastExecuteTime(Date lastExecuteTime) {
		this.lastExecuteTime = lastExecuteTime;
	}

	public Date getNextExecuteTime() {
		return nextExecuteTime;
	}

	public void setNextExecuteTime(Date nextExecuteTime) {
		this.nextExecuteTime = nextExecuteTime;
	}

	public String getTenantId() { return tenantId; }
	public void setTenantId(String tenantId) { this.tenantId = tenantId; }

	public Integer getExecuteCount() {
		return executeCount;
	}

	public void setExecuteCount(Integer executeCount) {
		this.executeCount = executeCount;
	}
}
