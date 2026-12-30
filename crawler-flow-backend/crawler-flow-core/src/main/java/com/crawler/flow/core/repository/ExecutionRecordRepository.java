package com.crawler.flow.core.repository;

import java.util.Date;
import java.util.List;

import com.crawler.flow.core.model.ExecutionRecord;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ExecutionRecordRepository extends JpaRepository<ExecutionRecord, String> {

    @org.springframework.data.jpa.repository.Modifying(clearAutomatically=true,flushAutomatically=true)
    @Query("update ExecutionRecord r set r.status=:status where r.id=:id and r.status in ('RUNNING','PAUSED')")
    int updateActiveStatus(@Param("id") String id,@Param("status") String status);

    @org.springframework.data.jpa.repository.Modifying(clearAutomatically=true,flushAutomatically=true)
    @Query("update ExecutionRecord r set r.outputCount=:outputs,r.nodeTimingsJson=:timings where r.id=:id and r.status in ('RUNNING','PAUSED')")
    int updateProgress(@Param("id") String id,@Param("outputs") int outputs,@Param("timings") String timings);

	@Query(value="select r.* from sp_execution_record r where (exists(select 1 from sp_flow f where f.id=r.flow_id and coalesce(f.tenant_id,'default')=:tenant) or exists(select 1 from sp_flow_trash a where a.id=r.flow_id and a.tenant_id=:tenant) or (r.flow_id is null and :tenant='default')) "
		+ "and (:flow is null or r.flow_id=:flow) and (:status is null or r.status=:status) and (:trigger is null or r.trigger_type=:trigger) "
		+ "and (:category is null or (r.status in ('FAILED','PARTIALLY_SUCCEEDED') and coalesce(r.failure_category,'OTHER')=:category)) and (:keyword is null or lower(r.flow_name) like concat('%',lower(:keyword),'%')) "
		+ "and (:from is null or r.start_time>=:from) and (:to is null or r.start_time<:to) order by r.start_time desc,r.id desc",
		countQuery="select count(*) from sp_execution_record r where (exists(select 1 from sp_flow f where f.id=r.flow_id and coalesce(f.tenant_id,'default')=:tenant) or exists(select 1 from sp_flow_trash a where a.id=r.flow_id and a.tenant_id=:tenant) or (r.flow_id is null and :tenant='default')) "
		+ "and (:flow is null or r.flow_id=:flow) and (:status is null or r.status=:status) and (:trigger is null or r.trigger_type=:trigger) "
		+ "and (:category is null or (r.status in ('FAILED','PARTIALLY_SUCCEEDED') and coalesce(r.failure_category,'OTHER')=:category)) and (:keyword is null or lower(r.flow_name) like concat('%',lower(:keyword),'%')) "
		+ "and (:from is null or r.start_time>=:from) and (:to is null or r.start_time<:to)",nativeQuery=true)
	Page<ExecutionRecord> filtered(@Param("tenant")String tenant,@Param("flow")String flow,@Param("status")String status,@Param("trigger")String trigger,@Param("category")String category,@Param("keyword")String keyword,@Param("from")Date from,@Param("to")Date to,Pageable pageable);

	@Query("select r from ExecutionRecord r where (:flowId is null or r.flowId = :flowId) "
			+ "and (:status is null or r.status = :status) "
			+ "and (:triggerType is null or r.triggerType = :triggerType) "
			+ "and (:from is null or r.startTime >= :from) order by r.startTime desc")
	Page<ExecutionRecord> search(@Param("flowId") String flowId, @Param("status") String status,
			@Param("triggerType") String triggerType, @Param("from") Date from, Pageable pageable);

	/** [status, count, avgDurationMs, sumOutputCount] */
	@Query("select r.status, count(r), avg(r.durationMs), sum(r.outputCount) from ExecutionRecord r "
			+ "where (:flowId is null or r.flowId = :flowId) and (:from is null or r.startTime >= :from) group by r.status")
	List<Object[]> statsByStatus(@Param("flowId") String flowId, @Param("from") Date from);

	/** [flowId, flowName, total, successCount, failedCount, avgDurationMs, lastStartTime, sumOutputCount] */
	@Query("select r.flowId, max(r.flowName), count(r), "
			+ "sum(case when r.status = 'SUCCESS' then 1 else 0 end), "
			+ "sum(case when r.status = 'FAILED' then 1 else 0 end), "
			+ "avg(r.durationMs), max(r.startTime), sum(r.outputCount) "
			+ "from ExecutionRecord r where (:from is null or r.startTime >= :from) "
			+ "group by r.flowId order by count(r) desc")
	List<Object[]> statsByFlow(@Param("from") Date from);

	@Query("select max(r.startTime) from ExecutionRecord r where (:flowId is null or r.flowId = :flowId)")
	Date lastStartTime(@Param("flowId") String flowId);

	/** 时间区间内执行数（仪表盘今日统计） */
	long countByStartTimeGreaterThanEqualAndStartTimeLessThan(Date from, Date to);

	/** 时间区间内指定状态执行数 */
	long countByStartTimeGreaterThanEqualAndStartTimeLessThanAndStatus(Date from, Date to, String status);

	/** 最近 N 条执行记录 */
	List<ExecutionRecord> findTop10ByOrderByStartTimeDesc();

	/** 某时间点之后的全部记录（仪表盘近7天按日聚合，Java 侧分组） */
	List<ExecutionRecord> findByStartTimeGreaterThanEqualOrderByStartTimeAsc(Date from);

	/** [flowId, flowName, failedCount] 失败次数 TOP（用 Pageable 限条数） */
	@Query("select r.flowId, max(r.flowName), count(r) from ExecutionRecord r "
			+ "where r.status = 'FAILED' group by r.flowId order by count(r) desc")
	List<Object[]> failureTopFlows(Pageable pageable);

	/** 失败归因聚合 [failureCategory, count] */
	@Query("select r.failureCategory, count(r) from ExecutionRecord r "
			+ "where r.failureCategory is not null and (:flowId is null or r.flowId = :flowId) "
			+ "and (:from is null or r.startTime >= :from) group by r.failureCategory order by count(r) desc")
	List<Object[]> statsByFailureCategory(@Param("flowId") String flowId, @Param("from") Date from);

	/** 告警 FAILURE_RATE：窗口内已完成统计 [finished, failed]；flowId 为 null 时统计全部流程 */
	@Query("select count(r), sum(case when r.status = 'FAILED' then 1 else 0 end) "
			+ "from ExecutionRecord r where r.status in ('SUCCESS', 'FAILED') "
			+ "and (:flowId is null or r.flowId = :flowId) and r.startTime >= :from")
	List<Object[]> finishedStats(@Param("flowId") String flowId, @Param("from") Date from);

	/** 告警 CONSECUTIVE_FAILURES：某流程最近已完成状态（新->旧，用 Pageable 限条数） */
	@Query("select r.status from ExecutionRecord r where r.flowId = :flowId "
			+ "and r.status in ('SUCCESS', 'FAILED') order by r.startTime desc, r.endTime desc")
	List<String> recentStatuses(@Param("flowId") String flowId, Pageable pageable);

    /** Same ownership rule as filtered(), including archived workflows. */
    String TENANT_SCOPE="(exists(select 1 from sp_flow f where f.id=r.flow_id and coalesce(f.tenant_id,'default')=:tenant) "
            +"or exists(select 1 from sp_flow_trash a where a.id=r.flow_id and a.tenant_id=:tenant) "
            +"or (r.flow_id is null and :tenant='default'))";

    @Query(value="select r.status,count(*),avg(r.duration_ms),sum(r.output_count),count(r.duration_ms) from sp_execution_record r where "+TENANT_SCOPE
            +" and (:flow is null or r.flow_id=:flow) and (:from is null or r.start_time>=:from) group by r.status",nativeQuery=true)
    List<Object[]> statsByStatusScoped(@Param("tenant")String tenant,@Param("flow")String flow,@Param("from")Date from);

    @Query(value="select r.flow_id,max(r.flow_name),count(*),sum(case when r.status='SUCCESS' then 1 else 0 end),"
            +"sum(case when r.status='FAILED' then 1 else 0 end),avg(r.duration_ms),max(r.start_time),sum(r.output_count),"
            +"sum(case when r.status='PARTIALLY_SUCCEEDED' then 1 else 0 end) from sp_execution_record r where "+TENANT_SCOPE
            +" and (:from is null or r.start_time>=:from) group by r.flow_id order by count(*) desc",nativeQuery=true)
    List<Object[]> statsByFlowScoped(@Param("tenant")String tenant,@Param("from")Date from);

    @Query(value="select max(r.start_time) from sp_execution_record r where "+TENANT_SCOPE
            +" and (:flow is null or r.flow_id=:flow) and (:from is null or r.start_time>=:from)",nativeQuery=true)
    Date lastStartTimeScoped(@Param("tenant")String tenant,@Param("flow")String flow,@Param("from")Date from);

    @Query(value="select count(*) from sp_execution_record r where "+TENANT_SCOPE
            +" and r.start_time>=:from and r.start_time<:to and (:status is null or r.status=:status)",nativeQuery=true)
    long countWindowScoped(@Param("tenant")String tenant,@Param("from")Date from,@Param("to")Date to,@Param("status")String status);

    @Query(value="select r.* from sp_execution_record r where "+TENANT_SCOPE
            +" and r.start_time>=:from and r.start_time<:to order by r.start_time asc,r.id asc",nativeQuery=true)
    List<ExecutionRecord> windowScoped(@Param("tenant")String tenant,@Param("from")Date from,@Param("to")Date to);

    @Query(value="select r.* from sp_execution_record r where "+TENANT_SCOPE+" order by r.start_time desc,r.id desc",nativeQuery=true)
    List<ExecutionRecord> recentScoped(@Param("tenant")String tenant,Pageable pageable);

    @Query(value="select r.flow_id,max(r.flow_name),count(*) from sp_execution_record r where "+TENANT_SCOPE
            +" and r.status='FAILED' group by r.flow_id order by count(*) desc",nativeQuery=true)
    List<Object[]> failureTopFlowsScoped(@Param("tenant")String tenant,Pageable pageable);

    @Query(value="select coalesce(r.failure_category,'OTHER'),count(*) from sp_execution_record r where "+TENANT_SCOPE
            +" and r.status in ('FAILED','PARTIALLY_SUCCEEDED') and (:flow is null or r.flow_id=:flow)"
            +" and (:from is null or r.start_time>=:from) group by coalesce(r.failure_category,'OTHER') order by count(*) desc",nativeQuery=true)
    List<Object[]> statsByFailureCategoryScoped(@Param("tenant")String tenant,@Param("flow")String flow,@Param("from")Date from);
}
