package org.crawler.flow.core.service;

import static org.crawler.flow.core.repository.ExecutionOutputRepository.VISIBLE_OUTPUT;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import com.alibaba.fastjson2.JSON;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Read-only dataset exploration. Deletes require an expiring, tenant-bound preview token. */
@Service
public class DataCenterService {
    public static final int SAMPLE_LIMIT=5000;
    private final JdbcTemplate jdbc;
    private final Map<String,Preview> previews=new ConcurrentHashMap<>();
    private record Preview(String tenant,String flow,Timestamp before,long count,long expires) {}
    public DataCenterService(JdbcTemplate jdbc){this.jdbc=jdbc;}
    public void guard(String tenant,String flow){
        if(flow==null||flow.isBlank()||jdbc.queryForObject("select count(*) from sp_flow where id=? and coalesce(tenant_id,'default')=?",Long.class,flow,tenant)==0)
            throw new IllegalArgumentException("流程不存在或不属于当前租户");
    }
    public List<Map<String,Object>> datasets(String tenant){
        return jdbc.queryForList("select f.id,f.name,f.enabled,count(o.id) savedRows,count(distinct o.execution_id) batches,min(o.create_date) firstSaved,max(o.create_date) lastSaved,coalesce(sum(length(o.data_json)),0) dataBytes from sp_flow f left join sp_execution_output o on o.flow_id=f.id and "+VISIBLE_OUTPUT+" where coalesce(f.tenant_id,'default')=? group by f.id,f.name,f.enabled order by f.name",tenant);
    }
    public List<Map<String,Object>> executions(String tenant,String flow){
        guard(tenant,flow);
        return jdbc.queryForList("select r.id,r.status,r.start_time startTime,r.output_count outputCount,r.trigger_type triggerType,(select count(*) from sp_execution_output o where o.execution_id=r.id) savedRows from sp_execution_record r where r.flow_id=? and (coalesce(r.trigger_type,'')<>'TEST' or exists(select 1 from sp_trial_result t where t.id=r.id and t.status='FORMAL')) order by r.start_time desc limit 100",flow);
    }
    private record Selection(String where,List<Object> args) {}
    private Selection select(String tenant,String flow,String execution,String q){
        guard(tenant,flow);
        var args=new ArrayList<Object>();args.add(flow);
        String where="o.flow_id=? and "+VISIBLE_OUTPUT;
        if(execution!=null&&!execution.isBlank()){
            if(jdbc.queryForObject("select count(*) from sp_execution_record where id=? and flow_id=?",Long.class,execution,flow)==0)
                throw new IllegalArgumentException("执行记录不属于当前流程");
            where+=" and o.execution_id=?";args.add(execution);
        }
        if(q!=null&&!q.isBlank()){
            if(q.length()>1000)throw new IllegalArgumentException("查询内容最多 1000 个字符");
            where+=" and locate(lower(?),lower(o.data_json))>0";args.add(q.trim());
        }
        return new Selection(where,args);
    }
    static String jsonPath(String field){
        if(field==null||field.length()>500||field.indexOf('\0')>=0)throw new IllegalArgumentException("字段名不符合限制");
        return "$["+JSON.toJSONString(field)+"]";
    }
    @Transactional(readOnly=true)
    public Map<String,Object> rows(String tenant,String flow,String execution,String q,String sort,boolean desc,int page,int limit){
        Selection selected=select(tenant,flow,execution,q);
        long saved=jdbc.queryForObject("select count(*) from sp_execution_output o where o.flow_id=? and "+VISIBLE_OUTPUT+(execution!=null&&!execution.isBlank()?" and o.execution_id=?":""),Long.class,execution!=null&&!execution.isBlank()?new Object[]{flow,execution}:new Object[]{flow});
        long total=jdbc.queryForObject("select count(*) from sp_execution_output o where "+selected.where,Long.class,selected.args.toArray());
        List<Object> args=new ArrayList<>(selected.args);
        String order=order(sort,desc,execution,args);
        int size=Math.max(1,Math.min(SAMPLE_LIMIT,limit)),p=Math.max(1,page);
        args.add(size);args.add(((long)p-1)*size);
        var raw=jdbc.queryForList("select o.data_json from sp_execution_output o where "+selected.where+" order by "+order+" limit ? offset ?",args.toArray());
        var rows=new ArrayList<Map<String,Object>>();
        for(var r:raw)rows.add(parse(r.get("data_json")));
        var fields=new LinkedHashSet<String>();rows.forEach(r->fields.addAll(r.keySet()));
        // JSON_KEYS collects every distinct schema in the selected result, independently of the page.
        for(var r:jdbc.queryForList("select distinct keys_table.field_name from sp_execution_output o join json_table(json_keys(if(json_valid(o.data_json),o.data_json,'{}')),'$[*]' columns(field_name varchar(500) path '$')) keys_table on true where "+selected.where+" limit 501",selected.args.toArray())){
            Object field=r.get("field_name");if(field!=null)fields.add(String.valueOf(field));
            if(fields.size()>500)throw new IllegalArgumentException("结果字段超过 500 列，请指定单个执行批次");
        }
        var result=new LinkedHashMap<String,Object>();
        result.put("rows",rows);result.put("total",total);result.put("savedRows",saved);
        result.put("sampledRows",total);result.put("limited",false);result.put("limit",size);result.put("fields",fields);result.put("page",p);result.put("pageSize",size);result.put("serverSide",true);
        return result;
    }
    private static String order(String sort,boolean desc,String execution,List<Object> args){
        String order=execution!=null&&!execution.isBlank()?"o.row_index asc,o.create_date desc,o.id asc":"o.create_date desc,o.row_index asc,o.id asc";
        if(sort!=null&&!sort.isBlank()){
            // Field names are bound JSON paths, never SQL identifiers.
            String path="$."+JSON.toJSONString(sort);
            if(sort.length()>500)throw new IllegalArgumentException("排序字段过长");
            String value="json_unquote(json_extract(if(json_valid(o.data_json),o.data_json,'{}'),?))";
            order="case when "+value+" regexp '^-?[0-9]+([.][0-9]+)?$' then 0 else 1 end,"+
                "case when "+value+" regexp '^-?[0-9]+([.][0-9]+)?$' then cast("+value+" as decimal(40,10)) end "+(desc?"desc":"asc")+","+value+" "+(desc?"desc":"asc")+",o.id asc";
            args.add(path);args.add(path);args.add(path);args.add(path);
        }
        return order;
    }
    /** Validate against the visible batch schema, independently of the text filter. */
    @Transactional(readOnly=true)
    public List<String> exportColumns(String tenant,String flow,String execution,List<String> requested){
        Selection selected=select(tenant,flow,execution,null);
        var fields=new LinkedHashSet<String>();
        for(var row:jdbc.queryForList("select distinct keys_table.field_name from sp_execution_output o join json_table(json_keys(if(json_valid(o.data_json),o.data_json,'{}')),'$[*]' columns(field_name varchar(500) path '$')) keys_table on true where "+selected.where+" limit 501",selected.args.toArray())){
            Object field=row.get("field_name");if(field!=null)fields.add(String.valueOf(field));
        }
        if(fields.size()>500)throw new IllegalArgumentException("结果字段超过 500 列，请指定单个执行批次");
        if(requested!=null&&(requested.isEmpty()||requested.size()>500||!fields.containsAll(requested)))
            throw new IllegalArgumentException("导出字段不存在或已变化，请重新选择有效字段");
        return requested==null?new ArrayList<>(fields):new ArrayList<>(requested);
    }
    static Map<String,Object> parse(Object json){
        try{var map=JSON.parseObject(String.valueOf(json));return map==null?new LinkedHashMap<>():new LinkedHashMap<>(map);}
        catch(Exception e){return new LinkedHashMap<>(Map.of("解析错误","该历史行不是有效 JSON"));}
    }
    /** Bounded pages, complete scope. The callback never retains an unbounded database result. */
    @Transactional(readOnly=true)
    public long visitBefore(String tenant,String flow,java.sql.Timestamp before,java.util.function.Consumer<Map<String,Object>> consumer){
        guard(tenant,flow);
        var args=new ArrayList<Object>(List.of(flow,before));
        return scan(new Selection("o.flow_id=? and o.create_date<? and "+VISIBLE_OUTPUT+" and exists(select 1 from sp_execution_record r where r.id=o.execution_id and r.end_time is not null)",args),consumer);
    }
    @Transactional(readOnly=true)
    public long visit(String tenant,String flow,String execution,String q,java.util.function.Consumer<Map<String,Object>> consumer){
        return scan(select(tenant,flow,execution,q),consumer);
    }
    private long scan(Selection selection,java.util.function.Consumer<Map<String,Object>> consumer){
        String cursor="";long total=0;
        while(true){
            var args=new ArrayList<>(selection.args);args.add(cursor);
            var chunk=jdbc.queryForList("select o.id,o.data_json from sp_execution_output o where "+selection.where+" and o.id>? order by o.id limit 1000",args.toArray());
            if(chunk.isEmpty())return total;
            for(var item:chunk){consumer.accept(parse(item.get("data_json")));total++;}
            cursor=String.valueOf(chunk.get(chunk.size()-1).get("id"));
        }
    }
    @Transactional(readOnly=true)
    public List<Map<String,Object>> completeRows(String tenant,String flow,String execution,String q){
        return completeRows(tenant,flow,execution,q,null,false);
    }
    @Transactional(readOnly=true)
    public List<Map<String,Object>> completeRows(String tenant,String flow,String execution,String q,String sort,boolean desc){
        Selection selected=select(tenant,flow,execution,q);
        var result=new ArrayList<Map<String,Object>>();long bytes=0;
        while(true){
            var args=new ArrayList<>(selected.args);
            String order=order(sort,desc,execution,args);
            args.add(1000);args.add(result.size());
            var chunk=jdbc.queryForList("select o.data_json from sp_execution_output o where "+selected.where+" order by "+order+" limit ? offset ?",args.toArray());
            if(chunk.isEmpty())return result;
            for(var item:chunk){
                var row=parse(item.get("data_json"));bytes+=JSON.toJSONBytes(row).length;
                if(result.size()>=250000||bytes>32L*1024*1024)throw new IllegalArgumentException("导出超过 250000 行或 32 MB，请按执行批次拆分导出；没有生成截断文件");
                result.add(row);
            }
            if(chunk.size()<1000)return result;
        }
    }
    private static int compareValue(Object a,Object b){
        try{return new java.math.BigDecimal(String.valueOf(a)).compareTo(new java.math.BigDecimal(String.valueOf(b)));}catch(Exception ignored){return String.valueOf(a==null?"":a).compareToIgnoreCase(String.valueOf(b==null?"":b));}
    }
    @Transactional
    public Map<String,Object> compare(String tenant,String flow,String before,String after,String key){
        return new DataComparisonService(jdbc,this).create(tenant,flow,before,after,key);
    }
    public static Map<String,Object> compareRows(List<Map<String,Object>> before,List<Map<String,Object>> after,String key){
        if(key==null||key.isBlank())throw new IllegalArgumentException("请指定唯一键字段");
        var a=index(before,key);var b=index(after,key);var added=new ArrayList<>();var removed=new ArrayList<>();var changed=new ArrayList<>();
        b.forEach((k,v)->{if(!a.containsKey(k))added.add(v);else if(!a.get(k).equals(v))changed.add(Map.of("key",k,"before",a.get(k),"after",v));});
        a.forEach((k,v)->{if(!b.containsKey(k))removed.add(v);});
        var out=new LinkedHashMap<String,Object>();out.put("added",added);out.put("removed",removed);out.put("changed",changed);out.put("unchanged",b.size()-added.size()-changed.size());return out;
    }
    private static Map<String,Map<String,Object>> index(List<Map<String,Object>> rows,String key){
        var out=new LinkedHashMap<String,Map<String,Object>>();for(var row:rows){Object value=row.get(key);if(value==null||String.valueOf(value).isBlank())throw new IllegalArgumentException("唯一键含空值，请改选字段");String id=JSON.toJSONString(value);if(out.putIfAbsent(id,row)!=null)throw new IllegalArgumentException("唯一键含重复值，请改选字段");}return out;
    }
    private static final String CLEAN_WHERE="flow_id=? and create_date<? and exists (select 1 from sp_execution_record r where r.id=sp_execution_output.execution_id and r.flow_id=? and (coalesce(r.trigger_type,'')<>'TEST' or exists(select 1 from sp_trial_result t where t.id=r.id and t.status='FORMAL')) and r.status not in ('RUNNING','QUEUED','PAUSED'))";
    public Map<String,Object> cleanupPreview(String tenant,String flow,String date){
        guard(tenant,flow);
        LocalDate day;
        try{day=LocalDate.parse(date);}catch(Exception e){throw new IllegalArgumentException("请选择有效日期");}
        if(!day.isBefore(LocalDate.now()))throw new IllegalArgumentException("只允许清理今天以前的历史输出");
        Timestamp cutoff=Timestamp.from(day.atStartOfDay(ZoneId.systemDefault()).toInstant());
        long count=jdbc.queryForObject("select count(*) from sp_execution_output where "+CLEAN_WHERE,Long.class,flow,cutoff,flow);
        previews.entrySet().removeIf(e->e.getValue().expires<System.currentTimeMillis());
        if(previews.size()>=1000)throw new IllegalArgumentException("清理预览较多，请稍后再试");
        String token=UUID.randomUUID().toString();previews.put(token,new Preview(tenant,flow,cutoff,count,System.currentTimeMillis()+300000));
        return Map.of("count",count,"before",date,"token",token,"expiresInSeconds",300,"scope","仅删除历史输出行，保留流程和运行记录");
    }
    @Transactional
    public Map<String,Object> cleanup(String tenant,String token,long expected){
        Preview p=token==null?null:previews.remove(token);
        if(p==null||!p.tenant.equals(tenant)||p.expires<System.currentTimeMillis()||p.count!=expected)throw new IllegalArgumentException("清理预览已过期或不匹配，请重新预览");
        guard(tenant,p.flow);
        long current=jdbc.queryForObject("select count(*) from sp_execution_output where "+CLEAN_WHERE,Long.class,p.flow,p.before,p.flow);
        if(current!=p.count)throw new IllegalArgumentException("数据已变化，请重新预览");
        int deleted=jdbc.update("delete from sp_execution_output where "+CLEAN_WHERE,p.flow,p.before,p.flow);
        return Map.of("deleted",deleted,"recordsPreserved",true);
    }
}
