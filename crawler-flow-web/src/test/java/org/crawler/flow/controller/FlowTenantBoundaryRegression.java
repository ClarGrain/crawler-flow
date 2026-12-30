package org.crawler.flow.controller;

import java.lang.reflect.*;
import java.util.*;
import jakarta.servlet.http.*;
import org.crawler.flow.core.model.CrawlerFlow;
import org.crawler.flow.core.service.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

/** Standalone regression harness. No server, database, network or additional test dependencies. */
public class FlowTenantBoundaryRegression {
    static void check(boolean ok){if(!ok)throw new AssertionError();}
    static void denied(Runnable action){try{action.run();throw new AssertionError("cross-tenant access accepted");}catch(IllegalArgumentException expected){}}
    static class Flows extends CrawlerFlowService {
        String assigned;
        @Override public void assertTenant(String id,String tenant){if(!"own".equals(id)||!"tenant-a".equals(tenant))throw new IllegalArgumentException("outside tenant");}
        @Override public CrawlerFlow copy(String id){return new CrawlerFlow("new-copy","copy");}
        @Override public void assignTenant(String id,String tenant){check("new-copy".equals(id));assigned=tenant;}
        @Override public Map<String,Object> exportFlow(String id){return Map.of("id",id);}
    }
    static class Versions extends FlowVersionService {
        Versions(){super(null);}
        @Override public List<Map<String,Object>> list(String id){return List.of();}
        @Override public Map<String,Object> get(String id,int version){return Map.of("xml","<mxGraphModel/>");}
        @Override public String currentXml(String id){return "<mxGraphModel/>";}
        @Override public int rollback(String id,int version,String actor){return 3;}
    }
    static class Workspace extends WorkspaceService {
        Workspace(){super(null,null,null);}
        @Override public boolean archived(String tenant,String id){return "tenant-a".equals(tenant)&&"archived-own".equals(id);}
    }
    static class Jdbc extends JdbcTemplate {
        @Override @SuppressWarnings("unchecked") public <T>List<T> query(String sql,RowMapper<T> mapper,Object...args){check(sql.contains("tenant_id"));check("tenant-a".equals(args[0]));return (List<T>)List.of(new CrawlerFlow("own","own"));}
    }
    static void inject(Object obj,String field,Object value)throws Exception{Field f=obj.getClass().getDeclaredField(field);f.setAccessible(true);f.set(obj,value);}
    public static void main(String[] args)throws Exception{
        var controller=new CrawlerFlowController();var flows=new Flows();
        inject(controller,"crawlerFlowService",flows);inject(controller,"flowVersionService",new Versions());inject(controller,"workspace",new Workspace());inject(controller,"jdbc",new Jdbc());
        var session=(HttpSession)Proxy.newProxyInstance(HttpSession.class.getClassLoader(),new Class[]{HttpSession.class},(p,m,a)->m.getName().equals("getAttribute")?(a[0].equals("GF_TENANT")?"tenant-a":"editor-a"):null);
        var req=(HttpServletRequest)Proxy.newProxyInstance(HttpServletRequest.class.getClassLoader(),new Class[]{HttpServletRequest.class},(p,m,a)->m.getName().equals("getSession")?session:null);
        denied(()->controller.versions("other",req));denied(()->controller.version("other",1,req));denied(()->controller.versionDiff("other",1,0,req));
        denied(()->controller.versionRollback("other",1,req));denied(()->controller.export("other",req));denied(()->controller.copy("other",req));denied(()->controller.other("other",req));
        check(controller.versions("archived-own",req).isEmpty());check(controller.version("archived-own",1,req).containsKey("xml"));
        check(controller.versionDiff("archived-own",1,0,req).containsKey("nodesFrom"));denied(()->controller.versionRollback("archived-own",1,req));
        check(controller.versionRollback("own",1,req).get("newVersion").equals(3));check(controller.export("own",req).get("id").equals("own"));
        check(controller.copy("own",req).equals("new-copy"));check("tenant-a".equals(flows.assigned));check(controller.other(null,req).get(0).getId().equals("own"));
        check(controller.getClass().getMethod("copy",String.class,HttpServletRequest.class).isAnnotationPresent(org.springframework.transaction.annotation.Transactional.class));
        System.out.println("PASS flow version/export/copy/choices tenant boundaries and archived read-only access");
    }
}
