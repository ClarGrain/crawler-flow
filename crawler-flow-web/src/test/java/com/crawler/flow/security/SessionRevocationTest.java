package com.crawler.flow.security;

import java.io.*;
import java.lang.reflect.*;
import java.util.*;
import jakarta.servlet.http.*;
import com.crawler.flow.controller.AuthController;
import com.crawler.flow.core.service.UserService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.junit.jupiter.api.Test;
import com.crawler.flow.configuration.DataSourceTenantFilter;
import com.crawler.flow.core.service.DataSourceExecutionScope;
import com.crawler.flow.core.service.WorkspacePolicy;
import com.crawler.flow.websocket.WebSocketEditorServer;
import jakarta.websocket.Session;

/** Offline regression with isolated in-memory account rows and servlet sessions. */
public final class SessionRevocationTest {
    @Test void revokesStaleSessions()throws Exception{
        var identity=WebSocketEditorServer.identities;var policy=WebSocketEditorServer.permissions;
        boolean enabled=WebSocketEditorServer.authEnabled;
        try{main(new String[0]);}
        finally{WebSocketEditorServer.identities=identity;WebSocketEditorServer.permissions=policy;WebSocketEditorServer.authEnabled=enabled;}
    }
    @Test void sharedDatabaseRevokesEveryInstance()throws Exception{
        Accounts db=new Accounts();db.add("admin","admin","tenant-a");db.add("other","admin","tenant-b");
        UserService first=new UserService(db),second=new UserService(db);
        SessionIdentity firstIdentity=new SessionIdentity(first),secondIdentity=new SessionIdentity(second);
        Browser firstLogin=login(first,"admin"),secondLogin=login(second,"ADMIN"),other=login(first,"other");
        check(secondIdentity.refresh(firstLogin.session),"another instance rejected a current database session");
        check(firstIdentity.refresh(secondLogin.session),"instance-local state prevented session validation");
        second.updateRole("admin","viewer");
        check(firstIdentity.refresh(firstLogin.session)&&"viewer".equals(firstLogin.values.get(AuthInterceptor.SESSION_ROLE)),"cross-instance downgrade did not refresh role");
        second.setEnabled("ADMIN",false);first.setEnabled("admin",true);
        check(!firstIdentity.refresh(firstLogin.session)&&firstLogin.invalid,"cross-instance disable/re-enable revived first session");
        check(!secondIdentity.refresh(secondLogin.session)&&secondLogin.invalid,"cross-instance disable/re-enable revived second session");
        check(secondIdentity.refresh(other.session),"another account was revoked across instances");
        Browser fresh=login(second,"admin");
        check(firstIdentity.refresh(fresh.session),"fresh login did not use shared database version");
        check(Long.valueOf(1L).equals(fresh.values.get(AuthInterceptor.SESSION_VERSION)),"disable did not increment the persisted version exactly once");
    }
    @Test void passwordResetRevokesPreResetSessionsAndRotatesLoginId()throws Exception{
        Accounts db=new Accounts();db.add("admin","admin","tenant-a");
        UserService users=new UserService(db);
        Browser first=login(users,"admin"),second=login(users,"admin");
        check(first.rotations==1&&second.rotations==1,"login did not rotate the servlet session id");
        users.resetPassword("admin","newsecret123");
        SessionIdentity identity=new SessionIdentity(users);
        check(!identity.refresh(first.session)&&first.invalid,"password reset left first session alive");
        check(!identity.refresh(second.session)&&second.invalid,"password reset left second session alive");
        check(users.authenticate("admin","secret123")==null,"old password still valid");
        var fresh=users.authenticate("admin","newsecret123");
        check(fresh!=null&&Long.valueOf(1L).equals(fresh.get(UserService.SESSION_VERSION)),"new password failed to inherit session version");
    }
    @Test void csrfAndSystemAuditScopeAreEnforcedInInterceptor()throws Exception{
        Accounts db=new Accounts();db.add("admin","admin","tenant-a");db.add("system","admin","default");
        UserService users=new UserService(db);
        AuthInterceptor interceptor=new AuthInterceptor(null);field(interceptor,"enabled",true);
        field(interceptor,"identities",new SessionIdentity(users));
        Browser tenant=login(users,"admin"),system=login(users,"system");
        Response denied=new Response();
        check(!interceptor.preHandle(tenant.request("/crawler/run","GET",Map.of("Sec-Fetch-Site","cross-site")),denied.servlet,null)&&denied.status==403,
            "cross-site mutating GET was not rejected");
        check(interceptor.preHandle(tenant.request("/crawler/run","GET"),new Response().servlet,null),"same-origin mutating GET rejected");
        denied=new Response();
        check(!interceptor.preHandle(tenant.request("/auth/login","POST",Map.of("Sec-Fetch-Site","cross-site")),denied.servlet,null)&&denied.status==403,
            "cross-site sign in accepted");
        denied=new Response();
        check(!interceptor.preHandle(tenant.request("/auth/audit"),denied.servlet,null)&&denied.status==403,"non-system administrator read global audit");
        check(interceptor.preHandle(tenant.request("/auth/audit/changes"),new Response().servlet,null),"tenant-specific config audit denied");
        check(interceptor.preHandle(system.request("/auth/audit"),new Response().servlet,null),"system administrator denied");
    }
    @Test void tenantAdminUserOperationsPassTrustedScope()throws Exception{
        class ScopedUsers extends UserService {
            String scope;
            ScopedUsers(){super(new JdbcTemplate());}
            @Override public List<Map<String,Object>> list(String tenant){scope=tenant;return List.of();}
            @Override public void create(String username,String password,String role,String tenant){scope=tenant;}
            @Override public void resetPassword(String username,String password,String tenant){scope=tenant;}
            @Override public void updateRole(String username,String role,String tenant){scope=tenant;}
            @Override public void setEnabled(String username,boolean enabled,String tenant){scope=tenant;}
        }
        ScopedUsers users=new ScopedUsers();
        var audit=new com.crawler.flow.core.service.AuditService(new JdbcTemplate()){
            @Override public void record(String a,String b,String c,String d,String e){}
        };
        AuthController controller=new AuthController(users,audit);
        Browser tenant=new Browser();tenant.values.put(AuthInterceptor.SESSION_USER,"admin");
        tenant.values.put(AuthInterceptor.SESSION_ROLE,"admin");tenant.values.put(AuthInterceptor.SESSION_TENANT,"tenant-a");
        var req=tenant.request("/auth/users","POST");
        controller.listUsers(req);check("tenant-a".equals(users.scope),"tenant administrator got global list");
        controller.createUser(Map.of("username","test","password","example1"),req);
        check("tenant-a".equals(users.scope),"created user lost trusted scope");
        try{controller.createUser(Map.of("username","other","password","example2","tenantId","default"),req);throw new AssertionError("cross-tenant creation accepted");}
        catch(IllegalArgumentException expected){}
        controller.userRole(Map.of("username","other","role","admin"),req);check("tenant-a".equals(users.scope),"role modification omitted tenant predicate");
        controller.userPassword(Map.of("username","other","password","newexample1"),req);check("tenant-a".equals(users.scope),"password reset omitted tenant predicate");
        controller.userEnabled(Map.of("username","other","enabled",true),req);check("tenant-a".equals(users.scope),"enable omitted tenant predicate");
        tenant.values.put(AuthInterceptor.SESSION_TENANT,"default");
        controller.listUsers(req);check(users.scope==null,"system administrator cannot manage all tenants");
    }
    @Test void publicStaticResourcesAvoidIdentityQueries()throws Exception{
        Accounts db=new Accounts();db.add("admin","admin","tenant-a");
        UserService users=new UserService(db);SessionIdentity identities=new SessionIdentity(users);
        DataSourceTenantFilter filter=new DataSourceTenantFilter();field(filter,"identities",identities);
        Browser browser=login(users,"admin");
        for(String path:List.of("/css/app.css","/js/app.js","/resources/font.woff2","/favicon.ico")){
            int before=db.reads;
            filter.doFilter(browser.request(path),new Response().servlet,(request,response)->{});
            check(db.reads==before,"public static resource queried account state: "+path);
        }
        int beforeHead=db.reads;
        filter.doFilter(browser.request("/css/app.css","HEAD"),new Response().servlet,(request,response)->{});
        check(db.reads==beforeHead,"public HEAD resource queried account state");
        filter.doFilter(browser.request("/css/app.css","POST"),new Response().servlet,(request,response)->{});
        check(db.reads==beforeHead+1,"non-read resource request skipped identity refresh");
        for(String path:List.of("/auth/me","/users.html","/crawler/generated.js","/css/../auth/me","/css/%2e%2e/auth/me")){
            int before=db.reads;
            filter.doFilter(browser.request(path),new Response().servlet,(request,response)->{});
            check(db.reads==before+1,"protected or ambiguous path skipped identity refresh: "+path);
        }
    }
    static void check(boolean value,String message){if(!value)throw new AssertionError(message);}
    static void field(Object target,String name,Object value)throws Exception{
        Field f=target.getClass().getDeclaredField(name);f.setAccessible(true);f.set(target,value);
    }
    static final class Accounts extends JdbcTemplate {
        int reads;
        final Map<String,Map<String,Object>> rows=new HashMap<>();
        void add(String name,String role,String tenant){rows.put(name,new HashMap<>(Map.of("username",name,"hash",UserService.hashPassword("secret123"),"role",role,"enabled","1","tenantId",tenant,"sessionVersion",0L)));}
        Map<String,Object> account(Object username){
            return rows.values().stream().filter(row->String.valueOf(row.get("username")).equalsIgnoreCase(String.valueOf(username))).findFirst().orElse(null);
        }
        @Override public List<Map<String,Object>> queryForList(String sql,Object... args){
            check(sql.contains("session_version as sessionVersion"),"account snapshot omitted persisted session version");
            reads++;var row=account(args[0]);return row==null?List.of():List.of(new HashMap<>(row));
        }
        @Override public int update(String sql,Object... args){
            var row=account(args[args.length-1]);if(row==null)return 0;
            if(sql.contains("set role="))row.put("role",args[0]);
            if(sql.contains("set password_hash="))row.put("hash",args[0]);
            if(sql.contains("set enabled="))row.put("enabled",args[0]);
            if(sql.contains("session_version=session_version+1"))row.put("sessionVersion",((Number)row.get("sessionVersion")).longValue()+1);
            return 1;
        }
    }
    public static final class Browser {
        public final Map<String,Object> values=new HashMap<>();
        boolean invalid;
        int rotations;
        public final HttpSession session=(HttpSession)Proxy.newProxyInstance(HttpSession.class.getClassLoader(),new Class<?>[]{HttpSession.class},(p,m,a)->{
            if(m.getName().equals("invalidate")){invalid=true;values.clear();return null;}
            if(invalid)throw new IllegalStateException("invalid session");
            return switch(m.getName()){
                case "getAttribute" -> values.get(a[0]);
                case "setAttribute" -> {values.put((String)a[0],a[1]);yield null;}
                case "getId" -> "test-session";
                default -> null;
            };
        });
        public HttpServletRequest request(String path){return request(path,"GET");}
        public HttpServletRequest request(String path,String method){return request(path,method,Map.of("Sec-Fetch-Site","same-origin"));}
        public HttpServletRequest request(String path,String method,Map<String,String> headers){
            Map<String,Object> attributes=new HashMap<>();
            return (HttpServletRequest)Proxy.newProxyInstance(HttpServletRequest.class.getClassLoader(),new Class<?>[]{HttpServletRequest.class},(p,m,a)->switch(m.getName()){
                case "getSession" -> invalid?null:session;
                case "getRequestURI" -> path;
                case "getMethod" -> method;
                case "getHeader" -> headers.get(a[0]);
                case "changeSessionId" -> {rotations++;yield "rotated-test-session";}
                case "getRemoteAddr" -> "127.0.0.1";
                case "getAttribute" -> attributes.get(a[0]);
                case "setAttribute" -> {attributes.put((String)a[0],a[1]);yield null;}
                default -> m.getReturnType()==boolean.class?false:null;
            });
        }
    }
    static final class Response {
        int status=200;
        final HttpServletResponse servlet=(HttpServletResponse)Proxy.newProxyInstance(HttpServletResponse.class.getClassLoader(),new Class<?>[]{HttpServletResponse.class},(p,m,a)->switch(m.getName()){
            case "setStatus" -> {status=(int)a[0];yield null;}
            case "sendRedirect" -> {status=302;yield null;}
            case "getWriter" -> new PrintWriter(new StringWriter());
            default -> null;
        });
    }
    static Browser login(UserService users,String username)throws Exception{
        Browser browser=new Browser();
        var audit=new com.crawler.flow.core.service.AuditService(new JdbcTemplate()){
            @Override public void record(String a,String b,String c,String d,String e){}
        };
        var response=new AuthController(users,audit).login(Map.of("username",username,"password","secret123"),browser.request("/auth/login"));
        check(response.keySet().equals(Set.of("username","role","tenantId")),"login API exposed session version or changed response shape");
        return browser;
    }
    static Browser loginAttempt(UserService users,String username)throws Exception{
        try{return login(users,username);}catch(IllegalArgumentException denied){return null;}
    }
    static String socketTenant(Browser browser)throws Exception{
        return (String)socketCall("authenticatedTenant",new Class<?>[]{Session.class},browser);
    }
    static void socketAccess(Browser browser,String tenant)throws Exception{
        socketCall("requireTestAccess",new Class<?>[]{Session.class,String.class},browser,tenant);
    }
    static Object socketCall(String method,Class<?>[] types,Browser browser,Object... other)throws Exception{
        Session socket=(Session)Proxy.newProxyInstance(Session.class.getClassLoader(),new Class<?>[]{Session.class},
            (p,m,a)->m.getName().equals("getUserProperties")?Map.of("gf.trusted.http.session",browser.session):null);
        Method operation=WebSocketEditorServer.class.getDeclaredMethod(method,types);operation.setAccessible(true);
        Object[] args=new Object[other.length+1];args[0]=socket;System.arraycopy(other,0,args,1,other.length);
        try{return operation.invoke(null,args);}
        catch(InvocationTargetException e){if(e.getCause() instanceof Exception cause)throw cause;throw e;}
    }
    static void socketDenied(Browser browser,String message)throws Exception{
        try{socketTenant(browser);throw new AssertionError(message);}catch(IllegalArgumentException expected){}
    }
    public static void main(String[] args)throws Exception{
        Accounts accounts=new Accounts();accounts.add("admin","admin","tenant-a");accounts.add("other","admin","tenant-b");
        UserService users=new UserService(accounts);
        AuthInterceptor auth=new AuthInterceptor(null);field(auth,"enabled",true);
        SessionIdentity identity=new SessionIdentity(users);
        field(auth,"identities",identity);
        WebSocketEditorServer.identities=identity;WebSocketEditorServer.authEnabled=true;
        Browser admin=login(users,"admin"),second=login(users,"ADMIN"),disabledOnly=login(users,"admin"),other=login(users,"other");
        check(auth.preHandle(admin.request("/auth/users"),new Response().servlet,null),"normal administrator denied");
        check("tenant-a".equals(socketTenant(admin)),"normal WebSocket tenant changed");
        users.updateRole("admin","viewer");
        Response denied=new Response();
        check(!auth.preHandle(admin.request("/auth/users"),denied.servlet,null)&&denied.status==403,"downgraded session retained administrator access");
        check("viewer".equals(admin.values.get(AuthInterceptor.SESSION_ROLE)),"current role was not refreshed");
        socketDenied(second,"downgraded WebSocket retained editor access");
        check("viewer".equals(second.values.get(AuthInterceptor.SESSION_ROLE)),"WebSocket role was not refreshed");
        users.setEnabled("ADMIN",false);
        Response disabledResponse=new Response();
        check(!auth.preHandle(disabledOnly.request("/auth/me"),disabledResponse.servlet,null)&&disabledResponse.status==401&&disabledOnly.invalid,"disabled account retained an existing session");
        Browser disabled=loginAttempt(users,"admin");
        check(disabled==null,"disabled account could log in");
        users.setEnabled("admin",true);
        for(Browser old:List.of(admin,second)){
            Response expired=new Response();
            check(!auth.preHandle(old.request("/auth/me"),expired.servlet,null)&&expired.status==401,"disabled and re-enabled account revived an old session");
            check(old.invalid,"revoked session was not invalidated");
        }
        check(auth.preHandle(other.request("/auth/users"),new Response().servlet,null),"another account was revoked");
        Browser fresh=login(users,"admin");
        check(auth.preHandle(fresh.request("/auth/me"),new Response().servlet,null),"re-enabled account cannot log in afresh");
        check("tenant-a".equals(fresh.values.get(AuthInterceptor.SESSION_TENANT)),"tenant changed");
        users.updateRole("admin","editor");
        Browser editor=login(users,"admin"),disabledSocket=login(users,"admin");
        Map<String,Set<String>> grants=new HashMap<>();grants.put("tenant-c",Set.of("edit","run"));
        WorkspacePolicy policy=new WorkspacePolicy(new JdbcTemplate()){
            @Override public Set<String> grants(String tenant,String role){return grants.getOrDefault(tenant,Set.of());}
        };
        field(auth,"policy",policy);WebSocketEditorServer.permissions=policy;
        accounts.rows.get("admin").put("tenantId","tenant-c");
        DataSourceTenantFilter filter=new DataSourceTenantFilter();field(filter,"identities",identity);
        HttpServletRequest scopeRequest=editor.request("/crawler/run");
        filter.doFilter(scopeRequest,new Response().servlet,(request,response)->{
            check("tenant-c".equals(DataSourceExecutionScope.requestTenant()),"request scope retained old tenant");
            try{check(auth.preHandle(scopeRequest,(HttpServletResponse)response,null),"allowed matrix operation rejected");}
            catch(Exception e){throw new RuntimeException(e);}
        });
        check("default".equals(DataSourceExecutionScope.requestTenant()),"tenant scope leaked");
        check("tenant-c".equals(socketTenant(editor)),"WebSocket tenant was not refreshed");
        socketAccess(editor,"tenant-c");
        grants.put("tenant-c",Set.of("edit"));
        Response matrixDenied=new Response();
        check(!auth.preHandle(editor.request("/crawler/run"),matrixDenied.servlet,null)&&matrixDenied.status==403,"updated matrix grants ignored");
        try{socketAccess(editor,"tenant-c");throw new AssertionError("WebSocket ignored updated matrix");}
        catch(IllegalArgumentException expected){}
        AuthController controller=new AuthController(users,null);field(controller,"authEnabled",true);field(controller,"policy",policy);
        var me=controller.me(editor.request("/auth/me"));
        check("editor".equals(me.get("role"))&&"tenant-c".equals(me.get("tenantId"))&&Set.of("edit").equals(me.get("permissions")),"current identity or permissions response stale");
        users.setEnabled("admin",false);users.setEnabled("admin",true);
        socketDenied(disabledSocket,"disabled/re-enabled WebSocket revived old session");
        check(disabledSocket.invalid,"disabled socket session was not invalidated");
        Browser deleted=login(users,"admin");accounts.rows.remove("admin");
        Response deletedResponse=new Response();
        check(!auth.preHandle(deleted.request("/auth/me"),deletedResponse.servlet,null)&&deletedResponse.status==401,"deleted account retained access");
        Browser restored=login(users,"other");
        check(new SessionIdentity(new UserService(accounts)).refresh(restored.session)&&!restored.invalid,"fresh application instance did not accept the current persisted session version");
        Browser unversioned=new Browser();unversioned.values.put(AuthInterceptor.SESSION_USER,"other");unversioned.values.put(AuthInterceptor.SESSION_ROLE,"admin");
        check(!identity.refresh(unversioned.session)&&unversioned.invalid,"unversioned legacy session bypassed validation");
        field(auth,"enabled",false);
        check(auth.preHandle(new Browser().request("/auth/users"),new Response().servlet,null),"authentication-disabled mode changed");
        field(identity,"enabled",false);WebSocketEditorServer.authEnabled=false;
        Browser legacy=new Browser();
        check("default".equals(socketTenant(legacy)),"authentication-disabled WebSocket changed");
        filter.doFilter(legacy.request("/crawler/run"),new Response().servlet,(request,response)->check("default".equals(DataSourceExecutionScope.requestTenant()),"authentication-disabled tenant changed"));
        System.out.println("Session revocation, WebSocket, tenant and permissions regressions passed");
    }
}
