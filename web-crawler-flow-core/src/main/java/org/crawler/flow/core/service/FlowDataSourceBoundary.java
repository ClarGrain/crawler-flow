package org.crawler.flow.core.service;

import java.io.StringReader;
import java.util.*;
import javax.xml.parsers.DocumentBuilderFactory;
import org.xml.sax.InputSource;
import com.alibaba.fastjson2.JSON;
import org.crawler.flow.context.CrawlerContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/** Validates each datasource and recursively referenced subflow against one immutable tenant. */
@Service
public class FlowDataSourceBoundary {
    private final JdbcTemplate jdbc;
    private final DataSourceService sources;
    public FlowDataSourceBoundary(JdbcTemplate jdbc,DataSourceService sources){this.jdbc=jdbc;this.sources=sources;}
    public String tenantForFlow(String id){
        if(id==null||id.isBlank())throw new IllegalArgumentException("缺少流程编号");
        var tenants=jdbc.queryForList("select coalesce(tenant_id,'default') from sp_flow where id=?",String.class,id);
        if(tenants.size()!=1)throw new IllegalArgumentException("流程不存在或已经归档");
        return tenants.get(0);
    }
    public void bindSaved(CrawlerContext context,String id,String xml){
        String tenant=tenantForFlow(id);validate(tenant,xml);DataSourceExecutionScope.bind(context,tenant);
    }
    public void bindRequest(CrawlerContext context,String xml){
        String tenant=DataSourceExecutionScope.requestTenant();validate(tenant,xml);DataSourceExecutionScope.bind(context,tenant);
    }
    public void requireSource(CrawlerContext context,String sourceId){sources.require(DataSourceExecutionScope.tenant(context),sourceId);}
    public void requireChild(CrawlerContext context,String id){
        if(!DataSourceExecutionScope.tenant(context).equals(tenantForFlow(id)))throw new IllegalArgumentException("子流程不存在或不属于当前执行租户");
    }
    public void validate(String tenant,String xml){
        var pending=new ArrayDeque<String>();var visited=new HashSet<String>();pending.add(Objects.toString(xml,""));
        while(!pending.isEmpty()){
            if(visited.size()>256)throw new IllegalArgumentException("子流程依赖超过 256 个，无法安全验证");
            String content=pending.removeFirst();
            if(content.isBlank())continue;
            if(content.length()>2000000)throw new IllegalArgumentException("流程配置超过 2MB 验证限制");
            try{
                var factory=DocumentBuilderFactory.newInstance();
                factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl",true);
                factory.setFeature("http://xml.org/sax/features/external-general-entities",false);
                factory.setFeature("http://xml.org/sax/features/external-parameter-entities",false);
                factory.setXIncludeAware(false);factory.setExpandEntityReferences(false);
                var document=factory.newDocumentBuilder().parse(new InputSource(new StringReader(content)));
                var props=document.getElementsByTagName("JsonProperty");
                for(int i=0;i<props.getLength();i++){
                    var values=JSON.parseObject(props.item(i).getTextContent());if(values==null)continue;
                    String source=values.getString("datasourceId");if(source!=null&&!source.isBlank())sources.require(tenant,source);
                    if(!"process".equals(values.getString("shape")))continue;
                    String child=values.getString("flowId");if(child==null||child.isBlank())continue;
                    if(!tenant.equals(tenantForFlow(child)))throw new IllegalArgumentException("子流程不存在或不属于当前租户");
                    if(visited.add(child)){
                        var children=jdbc.queryForList("select xml from sp_flow where id=? and coalesce(tenant_id,'default')=?",String.class,child,tenant);
                        if(children.size()!=1)throw new IllegalArgumentException("子流程不存在或不属于当前租户");
                        pending.add(children.get(0));
                    }
                }
            }catch(IllegalArgumentException denied){throw denied;}
            catch(Exception invalid){throw new IllegalArgumentException("流程配置无法验证数据源与子流程归属");}
        }
    }
}
