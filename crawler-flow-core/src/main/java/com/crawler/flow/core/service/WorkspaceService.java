package com.crawler.flow.core.service;

import java.util.*;
import com.crawler.flow.core.job.CrawlerJobManager;
import com.crawler.flow.core.model.CrawlerFlow;
import com.crawler.flow.core.repository.CrawlerFlowRepository;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 工作空间内共用的分组和置顶。回收站与原流程互斥，保留 ID、版本和运行记录。 */
@Service
@Order(1)
public class WorkspaceService implements ApplicationRunner {
    private final JdbcTemplate jdbc;
    private final CrawlerFlowRepository flows;
    private final CrawlerJobManager jobs;

    public WorkspaceService(JdbcTemplate jdbc, CrawlerFlowRepository flows, CrawlerJobManager jobs) {
        this.jdbc=jdbc;
        this.flows=flows;
        this.jobs=jobs;
    }

    @Override public void run(ApplicationArguments args) {
        jdbc.execute("""
            create table if not exists sp_flow_label (
              flow_id varchar(64) primary key, folder varchar(64), tags varchar(255), pinned int default 0
            )""");
        jdbc.execute("""
            create table if not exists sp_flow_trash (
              id varchar(64) primary key, tenant_id varchar(64) not null, name varchar(128), xml longtext,
              cron varchar(255), create_date datetime, last_execute_time datetime, execute_count int,
              deleted_by varchar(128), deleted_at datetime not null
            )""");
    }

    public record LabelUpdate(List<String> ids, String folder, String tags, Boolean pinned) {}

    static String normalizeTags(String raw) {
        Set<String> tags = new LinkedHashSet<>();
        for (String tag: raw.split("[,，]")) {
            if (tag.isBlank()) continue;
            if (tag.trim().length()>24) throw new IllegalArgumentException("单个标签最多 24 个字符");
            tags.add(tag.trim());
        }
        if(tags.size()>8) throw new IllegalArgumentException("每个流程最多 8 个标签");
        return String.join(",",tags);
    }

    @Transactional
    public void label(String tenant, LabelUpdate update) {
        if(update.ids()==null || update.ids().isEmpty() || update.ids().size()>100)
            throw new IllegalArgumentException("请选择 1–100 个流程");
        if (update.folder()!=null && update.folder().length()>64)
            throw new IllegalArgumentException("分组最多 64 个字符");
        String folder=update.folder()==null?null:update.folder().trim();
        String tags=update.tags()==null?null:normalizeTags(update.tags());
        Integer pinned=update.pinned()==null?null:(update.pinned()?1:0);
        for(String id:new TreeSet<>(update.ids())) {
            List<String> locked=jdbc.queryForList("select id from sp_flow where id=? and coalesce(tenant_id,'default')=? for update", String.class,id,tenant);
            if(locked.isEmpty()) throw new IllegalArgumentException("流程不存在或无权修改");
            if(jdbc.queryForObject("select count(*) from sp_flow_label where flow_id=?", Integer.class,id)==0)
                jdbc.update("insert into sp_flow_label(flow_id) values(?)",id);
            jdbc.update("update sp_flow_label set folder=coalesce(?,folder),tags=coalesce(?,tags),pinned=coalesce(?,pinned) where flow_id=?",folder,tags,pinned,id);
        }
    }

    public List<Map<String,Object>> labels(String tenant) {
        return jdbc.queryForList("""
            select l.flow_id as id,l.folder,l.tags,l.pinned from sp_flow_label l
            join sp_flow f on f.id=l.flow_id where coalesce(f.tenant_id,'default')=? order by l.folder
            """,tenant);
    }

    public Page<CrawlerFlow> list(String tenant, String keyword, String enabled, String folder, String tag, boolean pinned, Pageable page) {
        return list(tenant,keyword,enabled,folder,tag,pinned,page,null);
    }
    public Page<CrawlerFlow> list(String tenant,String keyword,String enabled,String folder,String tag,boolean pinned,Pageable page,String favoriteUser){
        StringBuilder query = new StringBuilder(" from sp_flow f left join sp_flow_label l on f.id=l.flow_id where coalesce(f.tenant_id,'default')=?");
        List<Object> values=new ArrayList<>(List.of(tenant));
        if(keyword!=null && !keyword.isBlank()) {
            query.append(" and locate(lower(?), lower(f.name))>0");
            values.add(keyword.trim());
        }
        if("1".equals(enabled)||"0".equals(enabled)) {
            query.append(" and f.enabled=?");
            values.add(enabled);
        }
        if(folder!=null && !folder.isBlank()) {
            query.append(" and l.folder=?");
            values.add(folder);
        }
        if(tag!=null && !tag.isBlank()) {
            query.append(" and locate(concat(',',?,','),concat(',',l.tags,','))>0");
            values.add(tag);
        }
        if(favoriteUser!=null){
            query.append(" and exists(select 1 from sp_flow_favorite v where v.flow_id=f.id and v.tenant_id=? and v.username=?)");
            values.add(tenant);values.add(favoriteUser);
        }
        if(pinned) query.append(" and l.pinned=1");
        long total=jdbc.queryForObject("select count(*)"+query,Long.class,values.toArray());
        values.add(page.getPageSize());
        values.add(page.getOffset());
        List<String> ids=jdbc.queryForList("select f.id"+query+" order by coalesce(l.pinned,0) desc,f.create_date desc,f.id limit ? offset ?",String.class,values.toArray());
        Map<String,CrawlerFlow> byId=new HashMap<>();
        flows.findAllById(ids).forEach(flow->byId.put(flow.getId(),flow));
        return new PageImpl<>(ids.stream().map(byId::get).filter(Objects::nonNull).toList(),page,total);
    }

    @Transactional
    public void archive(String tenant,String id,String actor) {
        int archived=jdbc.update("""
            insert into sp_flow_trash(id,tenant_id,name,xml,cron,create_date,last_execute_time,execute_count,deleted_by,deleted_at)
            select id,coalesce(tenant_id,'default'),name,xml,cron,create_date,last_execute_time,execute_count,?,current_timestamp
            from sp_flow where id=? and coalesce(tenant_id,'default')=?
            """,actor,id,tenant);
        if(archived!=1) throw new IllegalArgumentException("流程不存在或已移入回收站");
        if(jdbc.queryForObject("select count(*) from sp_execution_record where flow_id=? and status in ('QUEUED','RUNNING','PAUSED')",Integer.class,id)>0)
            throw new IllegalArgumentException("该流程仍有未完成任务，请先停止任务");
        if(!jobs.remove(id)) throw new IllegalArgumentException("调度器未能移除任务，已取消删除");
        if(jdbc.update("delete from sp_flow where id=? and coalesce(tenant_id,'default')=?",id,tenant)!=1)
            throw new IllegalArgumentException("流程已变更，请刷新重试");
    }

    public boolean archived(String tenant,String id) {
        return jdbc.queryForObject("select count(*) from sp_flow_trash where tenant_id=? and id=?", Integer.class, tenant, id)>0;
    }

    public List<Map<String,Object>> trash(String tenant) {
        return jdbc.queryForList("select id,name,cron,deleted_by,deleted_at,execute_count from sp_flow_trash where tenant_id=? and xml is not null order by deleted_at desc",tenant);
    }

    @Transactional
    public void restore(String tenant,String id) {
        int restored=jdbc.update("""
            insert into sp_flow(id,tenant_id,name,xml,cron,enabled,create_date,last_execute_time,execute_count)
            select id,tenant_id,name,xml,cron,'0',create_date,last_execute_time,execute_count
            from sp_flow_trash where id=? and tenant_id=? and xml is not null
            """,id,tenant);
        if(restored!=1) throw new IllegalArgumentException("流程不存在或已恢复");
        jdbc.update("delete from sp_flow_trash where id=? and tenant_id=?",id,tenant);
    }
}
