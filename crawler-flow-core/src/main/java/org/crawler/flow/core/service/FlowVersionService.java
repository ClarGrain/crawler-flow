package org.crawler.flow.core.service;
import java.io.IOException;
import java.io.StringReader;
import java.util.*;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import org.w3c.dom.Element;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.SAXParseException;
import org.xml.sax.helpers.DefaultHandler;
import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
/**
 * 流程版本管理：每次保存自动留版（sp_flow_version），支持列表/查看/diff 摘要/一键回滚（回滚本身也留版）。
 */
@Service
public class FlowVersionService {
    private final JdbcTemplate jdbc;
    public FlowVersionService(JdbcTemplate jdbc){this.jdbc=jdbc;}

    /** 记录一个新版本，返回版本号（同一流程内递增）。 */
    public synchronized int record(String flowId,String name,String xml,String cron,String remark,String createdBy){
        Integer max=jdbc.queryForObject("select max(version_no) from sp_flow_version where flow_id=?",Integer.class,flowId);
        int no=(max==null?0:max)+1;
        jdbc.update("insert into sp_flow_version(id,flow_id,version_no,name,xml,cron,remark,created_by,create_date)"
            +" values(?,?,?,?,?,?,?,?,now())",
            UUID.randomUUID().toString().replace("-",""),flowId,no,name,xml,cron,
            remark==null?"":remark,createdBy==null?"":createdBy);
        return no;
    }
    /** 版本列表（不含 xml 正文，含长度）。 */
    public List<Map<String,Object>> list(String flowId){
        return jdbc.queryForList("select version_no as versionNo,name,cron,remark,created_by as createdBy,"
            +"create_date as createDate,char_length(xml) as xmlLength from sp_flow_version where flow_id=? order by version_no desc",flowId);
    }
    public Map<String,Object> get(String flowId,int versionNo){
        List<Map<String,Object>> rows=jdbc.queryForList("select version_no as versionNo,name,xml,cron,remark,"
            +"created_by as createdBy,create_date as createDate from sp_flow_version where flow_id=? and version_no=?",flowId,versionNo);
        if(rows.isEmpty()) throw new IllegalArgumentException("版本不存在: v"+versionNo);
        return rows.get(0);
    }
    /** 回滚到指定版本：覆盖 sp_flow 的 name/xml，并把回滚结果记为新版本，返回新版本号。 */
    @org.springframework.transaction.annotation.Transactional
    public int rollback(String flowId,int versionNo,String createdBy){
        Map<String,Object> v=get(flowId,versionNo);
        int n=jdbc.update("update sp_flow set name=?,xml=? where id=?",v.get("name"),v.get("xml"),flowId);
        if(n==0) throw new IllegalArgumentException("流程不存在: "+flowId);
        // 回滚仅还原定义，保留当前调度配置，并将实际生效的 Cron 记入新版本。
        String cron=jdbc.queryForObject("select cron from sp_flow where id=?",String.class,flowId);
        return record(flowId,(String)v.get("name"),(String)v.get("xml"),cron,
            "回滚到 v"+versionNo,createdBy);
    }
    /** Current active or archived definition. HTTP callers must verify tenant ownership first. */
    public String currentXml(String flowId){
        List<String> rows=jdbc.queryForList("select xml from sp_flow where id=? union all select xml from sp_flow_trash where id=?",String.class,flowId,flowId);
        if(rows.isEmpty())throw new IllegalArgumentException("流程不存在");
        return rows.get(0);
    }
    /** XML diff 摘要：节点数/连线数/各 shape 数量变化 + 行级增删数。 */
    public static Map<String,Object> diffSummary(String xmlA,String xmlB){
        Map<String,Object> d=new LinkedHashMap<>();
        XmlSummary cellsA=xmlSummary(xmlA), cellsB=xmlSummary(xmlB);
        d.put("nodesFrom",cellsA.nodes()); d.put("nodesTo",cellsB.nodes());
        d.put("edgesFrom",cellsA.edges()); d.put("edgesTo",cellsB.edges());
        d.put("shapesFrom",cellsA.shapes()); d.put("shapesTo",cellsB.shapes());
        Set<String> a=lines(xmlA), b=lines(xmlB);
        Set<String> added=new HashSet<>(b); added.removeAll(a);
        Set<String> removed=new HashSet<>(a); removed.removeAll(b);
        d.put("linesAdded",added.size()); d.put("linesRemoved",removed.size());
        d.put("sizeFrom",xmlA==null?0:xmlA.codePointCount(0,xmlA.length())); d.put("sizeTo",xmlB==null?0:xmlB.codePointCount(0,xmlB.length()));
        return d;
    }
    /** Invalid historical definitions retain size/line summaries, with no structural counts. */
    private record XmlSummary(int nodes,int edges,Map<String,Integer> shapes){}
    private static XmlSummary xmlSummary(String xml){
        int nodes=0,edges=0;
        Map<String,Integer> shapes=new TreeMap<>();
        if(xml==null||xml.isBlank()) return new XmlSummary(0,0,shapes);
        try{
            var factory=DocumentBuilderFactory.newInstance();
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING,true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl",true);
            factory.setFeature("http://xml.org/sax/features/external-general-entities",false);
            factory.setFeature("http://xml.org/sax/features/external-parameter-entities",false);
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD,"");
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA,"");
            factory.setXIncludeAware(false);
            factory.setExpandEntityReferences(false);
            var builder=factory.newDocumentBuilder();
            builder.setEntityResolver((publicId,systemId)->{throw new SAXException("External XML resources are disabled");});
            builder.setErrorHandler(new DefaultHandler(){
                @Override public void error(SAXParseException error)throws SAXException{throw error;}
                @Override public void fatalError(SAXParseException error)throws SAXException{throw error;}
            });
            var cells=builder.parse(new InputSource(new StringReader(xml))).getElementsByTagName("mxCell");
            for(int i=0;i<cells.getLength();i++){
                Element cell=(Element)cells.item(i);
                if("1".equals(cell.getAttribute("vertex"))) nodes++;
                if("1".equals(cell.getAttribute("edge"))) edges++;
                for(var child=cell.getFirstChild();child!=null;child=child.getNextSibling()){
                    if(!(child instanceof Element property)||!"JsonProperty".equals(property.getTagName())) continue;
                    try{
                        var values=JSON.parseObject(property.getTextContent());
                        Object shape=values==null?null:values.get("shape");
                        if(shape instanceof String name&&name.matches("[a-zA-Z]+")) shapes.merge(name,1,Integer::sum);
                    }catch(JSONException invalidProperty){
                        // A malformed property must not hide otherwise valid cell counts.
                    }
                }
            }
        }catch(ParserConfigurationException|SAXException|IOException invalid){
            return new XmlSummary(0,0,new TreeMap<>());
        }
        return new XmlSummary(nodes,edges,shapes);
    }
    static Set<String> lines(String s){
        Set<String> set=new HashSet<>();
        if(s!=null) for(String l:s.split("\\n")){String t=l.trim(); if(!t.isEmpty()) set.add(t);}
        return set;
    }
}
