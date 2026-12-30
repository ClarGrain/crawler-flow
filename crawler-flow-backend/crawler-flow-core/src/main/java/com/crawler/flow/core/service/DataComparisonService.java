package com.crawler.flow.core.service;

import com.alibaba.fastjson2.JSON;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Complete batch comparison. Rows live in indexed temporary storage, not a heap-sized sample. */
@Service
public class DataComparisonService {
    private final JdbcTemplate jdbc;
    private final DataCenterService data;
    public DataComparisonService(JdbcTemplate jdbc,DataCenterService data){this.jdbc=jdbc;this.data=data;}
    @Transactional
    public Map<String,Object> create(String tenant,String flow,String before,String after,String key){
        data.guard(tenant,flow);
        if(before==null||after==null||before.isBlank()||after.isBlank()||before.equals(after))throw new IllegalArgumentException("请选择两个不同批次");
        if(key==null||key.isBlank()||key.length()>500)throw new IllegalArgumentException("请选择有效的唯一键字段");
        for(String execution:List.of(before,after))
            if(jdbc.queryForObject("select count(*) from sp_execution_record where id=? and flow_id=? and end_time is not null",Long.class,execution,flow)!=1)
                throw new IllegalArgumentException("仅支持同一流程已结束的执行批次");
        String id=UUID.randomUUID().toString().replace("-","");
        jdbc.update("insert into sp_data_comparison(id,tenant_id,flow_id,before_id,after_id,key_field,status,create_date) values(?,?,?,?,?,?,'RUNNING',current_timestamp)",id,tenant,flow,before,after,key);
        try{
            stage(tenant,flow,before,key,id,"A");stage(tenant,flow,after,key,id,"B");
            jdbc.update("update sp_data_comparison set status='DONE' where id=?",id);
            return page(tenant,id,1,200);
        }catch(RuntimeException failure){
            jdbc.update("delete from sp_data_compare_row where job_id=?",id);
            jdbc.update("delete from sp_data_comparison where id=?",id);
            throw failure;
        }
    }
    private void stage(String tenant,String flow,String execution,String key,String job,String side){
        List<Object[]> batch=new ArrayList<>();
        data.visit(tenant,flow,execution,"",row->{
            Object value=row.get(key);
            if(value==null||String.valueOf(value).isBlank())throw new IllegalArgumentException("唯一键含空值，请改选字段");
            String serialized=JSON.toJSONString(canonical(value));
            if(serialized.length()>8192)throw new IllegalArgumentException("唯一键过长，请改选字段");
            String content=JSON.toJSONString(canonical(row));
            batch.add(new Object[]{job,side,hash(serialized),hash(content),content,serialized});
            if(batch.size()==500)flush(batch);
        });
        flush(batch);
    }
    private void flush(List<Object[]> batch){
        if(batch.isEmpty())return;
        try{jdbc.batchUpdate("insert into sp_data_compare_row(job_id,side,key_hash,data_hash,data_json,key_json) values(?,?,?,?,?,?)",batch);}
        catch(org.springframework.dao.DuplicateKeyException duplicate){throw new IllegalArgumentException("唯一键含重复值，请改选字段");}
        batch.clear();
    }
    static Object canonical(Object value){
        if(value instanceof Map<?,?> map){var sorted=new TreeMap<String,Object>();map.forEach((k,v)->sorted.put(String.valueOf(k),canonical(v)));return sorted;}
        if(value instanceof Collection<?> list)return list.stream().map(DataComparisonService::canonical).toList();
        return value;
    }
    static String hash(String value){
        try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));}
        catch(java.security.NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}
    }
    private static final String JOIN=" from sp_data_compare_row a left join sp_data_compare_row b on a.job_id=b.job_id and a.key_hash=b.key_hash and b.side=? where a.job_id=? and a.side=?";
    public Map<String,Object> page(String tenant,String id,int page,int limit){
        if(jdbc.queryForObject("select count(*) from sp_data_comparison where id=? and tenant_id=? and status='DONE'",Long.class,id,tenant)!=1)
            throw new IllegalArgumentException("对比不存在或已经过期");
        int size=Math.max(1,Math.min(500,limit));long offset=(long)(Math.max(1,page)-1)*size;
        var result=new LinkedHashMap<String,Object>();
        long added=count(id,"B","A"," and b.key_hash is null"),removed=count(id,"A","B"," and b.key_hash is null"),changed=count(id,"A","B"," and b.key_hash is not null and a.data_hash<>b.data_hash"),same=count(id,"A","B"," and b.key_hash is not null and a.data_hash=b.data_hash");
        result.put("comparisonId",id);result.put("addedTotal",added);result.put("removedTotal",removed);result.put("changedTotal",changed);result.put("unchanged",same);
        result.put("added",only(id,"B","A",size,offset));result.put("removed",only(id,"A","B",size,offset));
        var changes=new ArrayList<Map<String,Object>>();
        for(var row:jdbc.queryForList("select a.key_json,a.data_json before_data,b.data_json after_data"+JOIN+" and b.key_hash is not null and a.data_hash<>b.data_hash order by a.key_hash limit ? offset ?","B",id,"A",size,offset)){
            changes.add(Map.of("key",JSON.parse(String.valueOf(row.get("key_json"))),"before",DataCenterService.parse(row.get("before_data")),"after",DataCenterService.parse(row.get("after_data"))));
        }
        result.put("changed",changes);result.put("page",Math.max(1,page));result.put("pageSize",size);result.put("pages",Math.max(1,(Math.max(added,Math.max(removed,changed))+size-1)/size));
        result.put("limited",false);result.put("paginated",true);result.put("scope","完整批次比较，变化明细分页返回，7 天内可复查");
        return result;
    }
    private long count(String id,String side,String other,String condition){return jdbc.queryForObject("select count(*)"+JOIN+condition,Long.class,other,id,side);}
    private List<Map<String,Object>> only(String id,String side,String other,int size,long offset){
        return jdbc.queryForList("select a.data_json"+JOIN+" and b.key_hash is null order by a.key_hash limit ? offset ?",other,id,side,size,offset).stream().map(row->DataCenterService.parse(row.get("data_json"))).toList();
    }
    @Scheduled(initialDelay=300000,fixedDelay=3600000)
    public void purgeTemporaryComparisons(){
        Date cutoff=new Date(System.currentTimeMillis()-7L*86400000);
        jdbc.update("delete from sp_data_compare_row where job_id in (select id from sp_data_comparison where create_date<?)",cutoff);
        jdbc.update("delete from sp_data_comparison where create_date<?",cutoff);
    }
}
