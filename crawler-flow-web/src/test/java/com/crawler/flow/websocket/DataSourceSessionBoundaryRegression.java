package com.crawler.flow.websocket;

import java.lang.reflect.*;
import java.util.*;
import jakarta.servlet.http.*;
import jakarta.servlet.*;
import jakarta.websocket.Session;
import com.crawler.flow.configuration.DataSourceTenantFilter;
import com.crawler.flow.core.service.DataSourceExecutionScope;

/** Standalone authenticated-session checks. No network, server or database. */
public class DataSourceSessionBoundaryRegression {
    static void check(boolean value){if(!value)throw new AssertionError();}
    static void denied(Runnable operation){try{operation.run();throw new AssertionError("untrusted execution allowed");}catch(IllegalArgumentException expected){}}
    static HttpSession http(Map<String,Object> values){
        return (HttpSession)Proxy.newProxyInstance(DataSourceSessionBoundaryRegression.class.getClassLoader(),new Class[]{HttpSession.class},(p,m,a)->{
            if(m.getName().equals("getAttribute"))return values.get(a[0]);
            if(m.getName().equals("getId"))return "server-session";
            if(m.getName().equals("getAttributeNames"))return Collections.enumeration(values.keySet());
            return null;
        });
    }
    static Session socket(Map<String,Object> props){return (Session)Proxy.newProxyInstance(DataSourceSessionBoundaryRegression.class.getClassLoader(),new Class[]{Session.class},(p,m,a)->m.getName().equals("getUserProperties")?props:null);}
    public static void main(String[] args)throws Exception{
        WebSocketEditorServer.authEnabled=true;
        // This boundary test supplies an already-validated identity. Revocation has separate coverage.
        var identities=new com.crawler.flow.security.SessionIdentity(null){
            @Override public boolean refresh(HttpSession session){return session.getAttribute("GF_USER")!=null;}
            @Override public void refresh(HttpServletRequest request){}
        };
        WebSocketEditorServer.identities=identities;
        denied(()->WebSocketEditorServer.authenticatedTenant(socket(new HashMap<>())));
        var identity=new HashMap<String,Object>(Map.of("GF_USER","editor","GF_ROLE","viewer","GF_TENANT","tenant-a"));
        var props=new HashMap<String,Object>();props.put(DataSourceHandshakeConfigurator.HTTP_SESSION,http(identity));props.put("GF_TENANT","tenant-b");
        denied(()->WebSocketEditorServer.authenticatedTenant(socket(props)));
        identity.put("GF_ROLE","editor");check("tenant-a".equals(WebSocketEditorServer.authenticatedTenant(socket(props))));
        identity.put("GF_ROLE","operator");denied(()->WebSocketEditorServer.authenticatedTenant(socket(props)));
        identity.put("GF_ROLE","editor");identity.remove("GF_USER");denied(()->WebSocketEditorServer.authenticatedTenant(socket(props)));
        identity.put("GF_USER","editor");
        var attributes=new HashMap<String,Object>();
        HttpServletRequest req=(HttpServletRequest)Proxy.newProxyInstance(DataSourceSessionBoundaryRegression.class.getClassLoader(),new Class[]{HttpServletRequest.class},(p,m,a)->switch(m.getName()){
            case "getSession" -> http(identity);case "getAttribute" -> attributes.get(a[0]);
            case "setAttribute" -> {attributes.put(String.valueOf(a[0]),a[1]);yield null;}
            case "removeAttribute" -> {attributes.remove(a[0]);yield null;}
            case "getDispatcherType" -> DispatcherType.REQUEST;
            case "getHeader","getParameter" -> "tenant-b";
            default -> m.getReturnType()==boolean.class?false:null;
        });
        HttpServletResponse resp=(HttpServletResponse)Proxy.newProxyInstance(DataSourceSessionBoundaryRegression.class.getClassLoader(),new Class[]{HttpServletResponse.class},(p,m,a)->null);
        try(var previous=DataSourceExecutionScope.request("outer")){
            var filter=new DataSourceTenantFilter();
            var identityField=DataSourceTenantFilter.class.getDeclaredField("identities");identityField.setAccessible(true);identityField.set(filter,identities);
            filter.doFilter(req,resp,(request,response)->check("tenant-a".equals(DataSourceExecutionScope.requestTenant())));
            check("outer".equals(DataSourceExecutionScope.requestTenant()));
        }
        check("default".equals(DataSourceExecutionScope.requestTenant()));
        System.out.println("Authenticated session, editor roles, tenant and request scope checks passed");
    }
}
