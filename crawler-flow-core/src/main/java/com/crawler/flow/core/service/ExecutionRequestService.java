package com.crawler.flow.core.service;

import java.net.URI;
import java.sql.Timestamp;
import java.util.*;
import com.alibaba.fastjson2.JSON;
import com.crawler.flow.context.CrawlerContext;
import com.crawler.flow.model.CrawlerNode;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.PlatformTransactionManager;

/** Bounded, best-effort request diagnostics with sanitized response excerpts. */
@Service
public class ExecutionRequestService {
    public static final int MAX_ROWS = 200, MAX_BODY = 4096;
    private static final Map<CrawlerContext, Binding> BINDINGS = Collections.synchronizedMap(new WeakHashMap<>());
    private record Binding(ExecutionRequestService service, String executionId) {}
    private final JdbcTemplate db;
    private final TransactionTemplate transactions;
    public ExecutionRequestService(JdbcTemplate db, PlatformTransactionManager manager) {
        this.db=db;
        transactions=new TransactionTemplate(manager);
        transactions.setPropagationBehavior(org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }
    public void bind(CrawlerContext context,String executionId) {
        if(context!=null && executionId!=null) BINDINGS.put(context,new Binding(this,executionId));
    }
    public void unbind(CrawlerContext context) { BINDINGS.remove(context); }
    public static void record(CrawlerContext context,CrawlerNode node,String method,String url,
            Integer status,String body,long startedAt,Throwable error) {
        Binding binding=context==null?null:BINDINGS.get(context);
        if(binding==null || node==null)return;
        try { binding.service.save(binding.executionId,node,method,url,status,body,startedAt,error); }
        catch(Exception e) { LoggerFactory.getLogger(ExecutionRequestService.class).warn("请求日志未保存，错误类型 {}",e.getClass().getSimpleName()); }
    }
    void save(String execution,CrawlerNode node,String method,String url,Integer status,String body,long startedAt,Throwable error) {
        long durationMs=Math.max(0,System.currentTimeMillis()-startedAt);
        String storedBody=redactBody(body);
        boolean truncated=storedBody.contains("[truncated");
        transactions.executeWithoutResult(tx->{
            // Serialize only this execution, so concurrent retries cannot exceed its quota.
            if(db.queryForList("select id from sp_execution_record where id=? and flow_id is not null for update",String.class,execution).isEmpty())return;
            long count=db.queryForObject("select count(*) from sp_execution_request_log where execution_id=?",Long.class,execution);
            if(count>=MAX_ROWS)return;
            int attempt=db.queryForObject("select count(*) from sp_execution_request_log where execution_id=? and node_id=?",Integer.class,execution,node.getNodeId())+1;
            db.update("insert into sp_execution_request_log(id,execution_id,node_id,node_name,node_shape,attempt,method,url,status_code,success,duration_ms,started_at,error_message,response_body,body_truncated) values(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                UUID.randomUUID().toString().replace("-",""),execution,limit(node.getNodeId(),64),limit(node.getNodeName(),128),limit(node.getStringJsonValue("shape"),32),attempt,
                limit(method,16),redactUrl(url),status,error==null && status!=null && status<400,
                durationMs,new Timestamp(startedAt),
                error==null?(status!=null&&status>=400?"HTTP "+status:null):limit(error.getClass().getSimpleName(),128),storedBody,truncated);
        });
    }
    private static final String SCOPE="exists(select 1 from sp_execution_record r where r.id=? and (exists(select 1 from sp_flow f where f.id=r.flow_id and coalesce(f.tenant_id,'default')=?) or exists(select 1 from sp_flow_trash f where f.id=r.flow_id and f.tenant_id=?)))";
    private void guard(String tenant,String execution) {
        if(tenant==null || tenant.isBlank() || db.queryForObject("select count(*) where "+SCOPE,Long.class,execution,tenant,tenant)!=1)
            throw new IllegalArgumentException("找不到执行记录或无权访问");
    }
    public Map<String,Object> list(String tenant,String execution,int page,int size) {
        guard(tenant,execution);
        int limit=Math.max(1,Math.min(100,size));
        long offset=(long)Math.max(0,page-1)*limit;
        long total=db.queryForObject("select count(*) from sp_execution_request_log where execution_id=?",Long.class,execution);
        var rows=db.queryForList("select "+columns(false)+" from sp_execution_request_log where execution_id=? order by started_at,id limit ? offset ?",execution,limit,offset);
        return Map.of("rows",rows,"total",total);
    }
    public Map<String,Object> detail(String tenant,String execution,String requestId) {
        guard(tenant,execution);
        var rows=db.queryForList("select "+columns(true)+" from sp_execution_request_log where execution_id=? and id=?",execution,requestId);
        if(rows.isEmpty())throw new IllegalArgumentException("找不到请求日志");
        return rows.get(0);
    }
    private static String columns(boolean detail) {
        return "id,execution_id as executionId,node_id as nodeId,node_name as nodeName,node_shape as nodeShape,attempt,method,url,status_code as statusCode,success,duration_ms as durationMs,started_at as startedAt,error_message as errorMessage,body_truncated as bodyTruncated"+(detail?",response_body as responseBody":"");
    }
    public static String redactUrl(String value) {
        try {
            URI uri=URI.create(value);
            if(uri.getHost()==null || !Set.of("http","https").contains(uri.getScheme()))return "[URL omitted]";
            return limit(uri.getScheme()+"://"+uri.getHost()+(uri.getPort()<0?"":":"+uri.getPort())+"/[path omitted]",1024);
        }catch(Exception e){return "[URL omitted]";}
    }
    private static final String SECRET_KEYS =
        "password|passwd|pwd|secret|token|authorization|cookie|session|api[-_]?key|credential|account|username|login|email|phone|mobile|身份证|密码|账号|帐号";
    private static final java.util.regex.Pattern SENSITIVE = java.util.regex.Pattern.compile("(?i)"+SECRET_KEYS);
    private static final java.util.regex.Pattern SECRET_VALUE = java.util.regex.Pattern.compile(
        "(?i)([\\x22']?(?:"+SECRET_KEYS+")[a-z0-9_-]{0,32}[\\x22']?\\s*[:：=]\\s*)"+
        "(?:\\x22[^\\x22]*\\x22|'[^']*'|[^\\s,;<>\\x22']+)");
    public static boolean sensitiveKey(String key) { return key!=null && SENSITIVE.matcher(key).find(); }
    public static boolean sensitiveUrl(String url) {
        try { URI uri=URI.create(url); return uri.getUserInfo()!=null || sensitiveKey(uri.getQuery()); }
        catch(Exception e) { return true; }
    }
    public static String redactBody(String body) {
        if(body==null || body.isEmpty())return "";
        // Bound parser work while retaining a useful excerpt even for large plain responses.
        boolean inputTruncated=body.length()>65536;
        String input=limit(body,65536);
        String sanitized;
        try {
            String jsonInput=body.length()<=1048576?body:input;
            sanitized=JSON.toJSONString(structure(JSON.parse(jsonInput),0));
        }
        catch(Exception e) {
            if(inputTruncated && (input.stripLeading().startsWith("{") || input.stripLeading().startsWith("[")))
                return "[response omitted: oversized or incomplete JSON]\n[truncated]";
            if(input.stripLeading().startsWith("<")) {
                var document=org.jsoup.Jsoup.parse(input);
                document.select("script,style,form,input,textarea,select,button,iframe,object,embed,svg,math,template,noscript,link,meta").remove();
                // No attributes are retained, including URLs, event handlers and hidden values.
                sanitized=org.jsoup.Jsoup.clean(document.body().html(),new org.jsoup.safety.Safelist()
                    .addTags("p","br","div","span","h1","h2","h3","h4","h5","h6","ul","ol","li","table","thead","tbody","tr","th","td","b","strong","i","em","pre","code","blockquote","a"));
            } else sanitized=input;
            sanitized=redactText(sanitized);
        }
        return excerpt(sanitized,inputTruncated);
    }
    private static Object structure(Object value,int depth) {
        if(depth>=16)return "[truncated: depth limit]";
        if(value instanceof Map<?,?> map){
            var result=new LinkedHashMap<String,Object>();
            int n=0;
            for(var entry:map.entrySet()){
                if(n++>=100){result.put("[truncated]",true);break;}
                String key=String.valueOf(entry.getKey());
                result.put(redactText(key),sensitiveKey(key)?"[REDACTED]":structure(entry.getValue(),depth+1));
            }
            return result;
        }
        if(value instanceof List<?> list){
            var result=new ArrayList<Object>();
            for(int i=0;i<Math.min(100,list.size());i++)result.add(structure(list.get(i),depth+1));
            if(list.size()>100)result.add("[truncated: item limit]");
            return result;
        }
        return value instanceof String text?redactText(text):value;
    }
    private static String redactText(String text) {
        String auth=text.replaceAll("(?i)\\b(Bearer|Basic)\\s+[A-Za-z0-9._~+/=-]+","$1 [REDACTED]");
        return SECRET_VALUE.matcher(auth).replaceAll("$1[REDACTED]")
            .replaceAll("[A-Za-z0-9._%+-]{1,128}@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}","[REDACTED]")
            .replaceAll("\\beyJ[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+\\b","[REDACTED]");
    }
    private static String excerpt(String value,boolean truncated) {
        String marker="\n[truncated]";
        return truncated || value.length()>MAX_BODY ? limit(value,MAX_BODY-marker.length())+marker : value;
    }
    private static String limit(String value,int max){return value==null?null:value.substring(0,Math.min(value.length(),max));}
}
