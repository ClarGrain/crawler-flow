package org.crawler.flow.core.repository;

import java.util.Date;
import java.util.List;

import org.crawler.flow.core.model.SelectorHealthRecord;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface SelectorHealthRecordRepository extends JpaRepository<SelectorHealthRecord, String> {

	/** 历史查询：flowId/status 为空表示不限，createDate 倒序 */
	@Query("select r from SelectorHealthRecord r where (:flowId is null or r.flowId = :flowId) "
			+ "and (:status is null or r.status = :status) order by r.createDate desc")
	Page<SelectorHealthRecord> search(@Param("flowId") String flowId, @Param("status") String status,
			Pageable pageable);

    String TENANT_SCOPE="exists (select 1 from sp_flow f where f.id = r.flow_id and coalesce(f.tenant_id,'default') = :tenant)";
    @Query(value="select r.* from sp_selector_health_record r where " + TENANT_SCOPE
            + " and (:flowId is null or r.flow_id = :flowId) and (:status is null or r.status = :status) order by r.create_date desc",
            countQuery="select count(*) from sp_selector_health_record r where " + TENANT_SCOPE
            + " and (:flowId is null or r.flow_id = :flowId) and (:status is null or r.status = :status)",nativeQuery=true)
    Page<SelectorHealthRecord> searchTenant(@Param("tenant") String tenant,@Param("flowId") String flowId,
            @Param("status") String status,Pageable pageable);
    @Query(value="select count(*) from sp_selector_health_record r where " + TENANT_SCOPE
            + " and r.create_date >= :from and (:status is null or r.status = :status)",nativeQuery=true)
    long countTenant(@Param("tenant") String tenant,@Param("status") String status,@Param("from") Date from);

	/** 同流程同选择器最近有效匹配数（OK/DROP/ZERO），用于算基线中位数 */
	@Query("select r.matchCount from SelectorHealthRecord r where r.flowId = :flowId "
			+ "and r.selector = :selector and r.matchCount is not null "
			+ "and r.status in ('OK','DROP','ZERO') order by r.createDate desc")
	List<Integer> recentMatchCounts(@Param("flowId") String flowId, @Param("selector") String selector,
			Pageable pageable);

	/** 某流程最近一条记录（概览页展示最近检查时间/状态） */
	List<SelectorHealthRecord> findByFlowIdOrderByCreateDateDesc(String flowId, Pageable pageable);

	/** 同流程同选择器最近异常记录（告警冷却判断：冷却期内复用未确认告警） */
	List<SelectorHealthRecord> findByFlowIdAndSelectorAndStatusInOrderByCreateDateDesc(
			String flowId, String selector, List<String> statuses, Pageable pageable);

	long countByStatusAndCreateDateGreaterThanEqual(String status, Date from);

	long countByCreateDateGreaterThanEqual(Date from);
}
