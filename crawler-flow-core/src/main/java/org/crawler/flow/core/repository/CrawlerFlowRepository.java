package org.crawler.flow.core.repository;

import java.util.Date;
import java.util.List;
import java.util.Optional;

import org.crawler.flow.core.model.CrawlerFlow;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.data.jpa.repository.Query;

/**
 * 爬虫资源库 实现爬虫的入库
 * @author Administrator
 *
 */
public interface CrawlerFlowRepository extends JpaRepository<CrawlerFlow, String>{

	@Modifying
	@Query(value = "insert into sp_flow(id,name,xml,enabled) values(?1,?2,?3,'0')",nativeQuery = true)
	public int insertCrawlerFlow(String id,String name,String xml);
	
	@Modifying
	@Query(value = "update sp_flow set name = ?2,xml = ?3 where id = ?1",nativeQuery = true)
	public int updateCrawlerFlow(String id,String name,String xml);
	
	@Modifying
	@Query(value = "update sp_flow set execute_count = 0 where id = ?1",nativeQuery = true)
	public int resetExecuteCount(String id);
	
	@Transactional
	@Modifying
	@Query(value = "update sp_flow set execute_count = ifnull(execute_count,0) + 1,last_execute_time = ?2,next_execute_time = ?3 where id = ?1",nativeQuery = true)
	public int executeCountIncrementAndExecuteTime(String id,Date lastExecuteTime,Date nextExecuteTime);
	
	@Transactional
	@Modifying
	@Query(value = "update sp_flow set execute_count = ifnull(execute_count,0) + 1,last_execute_time = ?2 where id = ?1",nativeQuery = true)
	public int executeCountIncrement(String id,Date lastExecuteTime);
	
	@Modifying
	@Query(value = "update sp_flow set cron = ?2,next_execute_time = ?3 where id = ?1",nativeQuery = true)
	public int resetCornExpression(String id,String cron,Date nextExecuteTime);
	
	@Modifying
	@Query(value = "update sp_flow set enabled = ?2 where id = ?1",nativeQuery = true)
	public int resetCrawlerStatus(String id,String enabled);
	
	@Query(value = "select new CrawlerFlow(id,name) from CrawlerFlow")
	public List<CrawlerFlow> selectFlows();
	
	@Query(value = "select new CrawlerFlow(id,name) from CrawlerFlow where id != ?1")
	public List<CrawlerFlow> selectOtherFlows(String id);

	/** 按名称模糊搜索（不区分大小写） */
	public Page<CrawlerFlow> findByNameContainingIgnoreCase(String keyword, Pageable pageable);

	/** 指定启用状态的流程数 */
	public long countByEnabled(String enabled);

	/** 对外多租户：按租户分页（存量 null 归 default），keyword 名称模糊 */
	@Query(value = "select * from sp_flow where coalesce(tenant_id,'default') = ?1 "
			+ "and (?2 = '' or lower(name) like lower(concat('%', ?2, '%'))) order by create_date desc",
			countQuery = "select count(*) from sp_flow where coalesce(tenant_id,'default') = ?1 "
			+ "and (?2 = '' or lower(name) like lower(concat('%', ?2, '%')))",
			nativeQuery = true)
	public Page<CrawlerFlow> findByTenant(String tenantId, String keyword, Pageable pageable);

	@Query(value = "select count(*) from sp_flow where id = ?1 and coalesce(tenant_id,'default') = ?2",
			nativeQuery = true)
	public long countInTenant(String id, String tenantId);

    @Query(value="select * from sp_flow where coalesce(tenant_id,'default') = ?1",nativeQuery=true)
    List<CrawlerFlow> findAllInTenant(String tenant);
    @Query(value="select * from sp_flow where id = ?1 and coalesce(tenant_id,'default') = ?2",nativeQuery=true)
    Optional<CrawlerFlow> findInTenant(String id,String tenant);
    @Query(value="select coalesce(tenant_id,'default') from sp_flow where id=?1",nativeQuery=true)
    Optional<String> tenantOfFlow(String id);

	@Modifying
	@Query(value = "update sp_flow set tenant_id = ?2 where id = ?1", nativeQuery = true)
	public int setTenant(String id, String tenantId);
}
