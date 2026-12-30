package org.crawler.flow.core.service;

import java.util.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.crawler.flow.core.model.CrawlerFlow;
import org.springframework.boot.*;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** User-scoped drafts and optimistic saving, serialized by the database row lock. */
@Service @Order(3)
public class EditorCollaborationService implements ApplicationRunner {
    private final JdbcTemplate jdbc;
    private final CrawlerFlowService flows;
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    private WorkspacePolicy audit;
    public EditorCollaborationService(JdbcTemplate jdbc,CrawlerFlowService flows){this.jdbc=jdbc;this.flows=flows;}
    @Override public void run(ApplicationArguments args){
        jdbc.execute("""
          create table if not exists sp_editor_draft (
            tenant_id varchar(64) not null, username varchar(128) not null, draft_key varchar(64) not null,
            xml longtext not null, base_revision varchar(64), updated_at datetime(3) not null,
            primary key(tenant_id,username,draft_key)
          )
          """);
    }
    public static String revision(String xml){
        try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(xml.getBytes(StandardCharsets.UTF_8)));}
        catch(java.security.NoSuchAlgorithmException e){throw new IllegalStateException(e);}
    }
    public Map<String,Object> current(String tenant,String id){
        flows.assertTenant(id,tenant);
        String xml=flows.get(id).getXml();
        return Map.of("xml",xml,"revision",revision(xml));
    }
    @Transactional public Map<String,Object> save(String tenant,String user,String id,String name,String xml,String expected){
        validate(xml);
        String before=null;
        if(id!=null&&!id.isBlank()){
            List<String> locked=jdbc.queryForList("select xml from sp_flow where id=? and coalesce(tenant_id,'default')=? for update",String.class,id,tenant);
            if(locked.isEmpty())throw new IllegalArgumentException("流程不存在或无权修改");
            String remote=locked.get(0);
            before=remote;
            if(expected==null||!expected.equals(revision(remote)))return Map.of("conflict",true,"xml",remote,"revision",revision(remote));
        }
        CrawlerFlow flow=new CrawlerFlow();flow.setId(id);flow.setName(name);flow.setXml(xml);
        flows.save(flow,"协作保存",user,tenant);
        if(audit!=null){
            // 只写变更规模及版本，不记录请求体、SQL 正文、凭据或样本值。
            var diff=FlowVersionService.diffSummary(before==null?"":before,xml);
            Integer current=jdbc.queryForObject("select coalesce(max(version_no),0) from sp_flow_version where flow_id=?",Integer.class,flow.getId());
            audit.change(tenant,user,"保存编排",flow.getId(),Map.of(
                "版本",List.of(Math.max(0,current-1),current),
                "节点数",List.of(diff.get("nodesFrom"),diff.get("nodesTo")),
                "连线数",List.of(diff.get("edgesFrom"),diff.get("edgesTo")),
                "定义字符数",List.of(diff.get("sizeFrom"),diff.get("sizeTo"))));
        }
        return Map.of("conflict",false,"id",flow.getId(),"revision",revision(xml));
    }
    public Map<String,Object> draft(String tenant,String user,String key){
        key(key);
        var rows=jdbc.queryForList("select xml,base_revision as revision,updated_at as updatedAt from sp_editor_draft where tenant_id=? and username=? and draft_key=?",tenant,user,key);
        if(rows.isEmpty())return Map.of();
        var row=rows.get(0);String stored=String.valueOf(row.get("xml"));
        row.put("draftRevision",revision(stored));
        if(stored.startsWith("{")){
            var payload=com.alibaba.fastjson2.JSON.parseObject(stored);
            row.put("xml",payload.getString("xml"));row.put("baseXml",payload.getString("baseXml"));
        }
        return row;
    }
    @Transactional public void saveDraft(String tenant,String user,String key,String xml,String base,String expected,String baseXml){
        key(key);validate(xml);
        if(baseXml!=null&&!baseXml.isBlank())validate(baseXml);
        String stored=com.alibaba.fastjson2.JSON.toJSONString(Map.of("xml",xml,"baseXml",Objects.toString(baseXml,"")));
        if(!"new".equals(key))flows.assertTenant(key,tenant);
        var old=jdbc.queryForList("select xml from sp_editor_draft where tenant_id=? and username=? and draft_key=? for update",String.class,tenant,user,key);
        if(!old.isEmpty()&&!Objects.equals(expected,revision(old.get(0))))
            throw new IllegalArgumentException("服务器草稿已被另一端更新，请重新读取后合并");
        int count=jdbc.update("update sp_editor_draft set xml=?,base_revision=?,updated_at=current_timestamp(3) where tenant_id=? and username=? and draft_key=?",stored,base,tenant,user,key);
        if(count==0)jdbc.update("insert into sp_editor_draft(tenant_id,username,draft_key,xml,base_revision,updated_at) values(?,?,?,?,?,current_timestamp(3))",tenant,user,key,stored,base);
    }
    public void deleteDraft(String tenant,String user,String key){key(key);jdbc.update("delete from sp_editor_draft where tenant_id=? and username=? and draft_key=?",tenant,user,key);}
    static void key(String key){if(key==null||!key.matches("[A-Za-z0-9_-]{1,64}"))throw new IllegalArgumentException("无效草稿编号");}
    static void validate(String xml){
        if(xml==null||xml.length()>800000)throw new IllegalArgumentException("流程 XML 不完整或超过 800,000 字符");
        try{
            var f=javax.xml.parsers.DocumentBuilderFactory.newInstance();
            f.setFeature("http://apache.org/xml/features/disallow-doctype-decl",true);
            f.setFeature("http://xml.org/sax/features/external-general-entities",false);
            f.setFeature("http://xml.org/sax/features/external-parameter-entities",false);
            f.setXIncludeAware(false);f.setExpandEntityReferences(false);
            var doc=f.newDocumentBuilder().parse(new org.xml.sax.InputSource(new java.io.StringReader(xml)));
            if(!"mxGraphModel".equals(doc.getDocumentElement().getTagName())||doc.getElementsByTagName("root").getLength()!=1)
                throw new IllegalArgumentException("流程必须包含唯一 root");
        }catch(Exception e){throw new IllegalArgumentException("无法解析流程 XML");}
    }
}
