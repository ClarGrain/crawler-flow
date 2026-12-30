package com.crawler.flow.security;
import java.util.*;
import jakarta.servlet.http.*;
import com.crawler.flow.core.service.AuditService;
import com.crawler.flow.core.service.WorkspacePolicy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;
/**
 * 登录与角色拦截（Session）。crawler.auth.enabled=false 时整体关闭（演示/内网）。
 * 角色：viewer 只读；editor 可编辑运行；admin 另可管用户与看审计。
 * 写操作自动记审计（登录/登出在 AuthController 单独记）。
 */
@Component
public class AuthInterceptor implements HandlerInterceptor {
    public static final String SESSION_USER="GF_USER", SESSION_ROLE="GF_ROLE", SESSION_TENANT="GF_TENANT";
    private static final List<String> MUTATING=List.of(
        "/crawler/save","/crawler/remove","/crawler/start","/crawler/stop","/crawler/run","/crawler/copy",
        "/crawler/import","/crawler/cron","/crawler/version/rollback",
        "/datasource/save","/datasource/remove","/datasource/test",
        "/crawler/proxies/save","/crawler/proxies/remove","/crawler/proxies/enable","/rest/run/",
        "/alerts/rules/save","/alerts/rules/remove","/alerts/records/ack",
        "/selector-health/check","/templates/import","/ai/config/save",
        "/crawler/credentials/save","/crawler/credentials/remove","/crawler/credentials/enable",
        "/crawler/run-params","/crawler/rate-limits/save","/crawler/rate-limits/remove",
        "/crawler/workspace/organize","/crawler/workspace/prioritize","/crawler/workspace/restore","/crawler/data-center/cleanup",
        "/alerts/records/resend","/alerts/records/resolve","/crawler/trials/promote","/crawler/credentials/probe",
        "/crawler/proxies/health/check","/crawler/debug/","/crawler/api-keys","/crawler/export-tasks");
    @Value("${crawler.auth.enabled:true}") private boolean enabled;
    public static final String SESSION_VERSION="GF_SESSION_VERSION";
    @org.springframework.beans.factory.annotation.Autowired private SessionIdentity identities;
    private final AuditService audit;
    @org.springframework.beans.factory.annotation.Autowired private WorkspacePolicy policy;
    @org.springframework.beans.factory.annotation.Autowired private ChangeRecorder recorder;
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    private com.crawler.flow.core.service.ApiKeyService apiKeyService;
    public AuthInterceptor(AuditService audit){this.audit=audit;}
    public boolean isEnabled(){return enabled;}

    @Override public boolean preHandle(HttpServletRequest req,HttpServletResponse resp,Object handler) throws Exception{
        if(!enabled) return true;
        String path=req.getRequestURI();
        if(path.equals("/health/ready")||path.equals("/login.html")||isPublicStaticResource(path,req.getMethod())||path.equals("/error")) return true;
        // Login CSRF can plant a different account in the victim's browser.
        if(path.equals("/auth/login")){
            if(!CsrfGuard.allowed(req)){json(resp,403,"请求来源校验失败");return false;}
            return true;
        }
        // 异步导出签名下载链接：免登录，控制器内验签+过期校验
        if("GET".equals(req.getMethod()) && path.matches("/crawler/export-tasks/[^/]+/download")) return true;
        identities.refresh(req);
        HttpSession session=req.getSession(false);
        String user=session==null?null:(String)session.getAttribute(SESSION_USER);
        String role=session==null?null:(String)session.getAttribute(SESSION_ROLE);
        if(user==null){
            // 只读 API Key：数据出口 GET 接口可用 X-API-Key 访问（限速429+审计）
            String apiKey=req.getHeader("X-API-Key");
            if(apiKey!=null && "GET".equals(req.getMethod()) && isApiKeyReadable(path) && apiKeyService!=null){
                try{
                    com.crawler.flow.core.model.ApiKey key=apiKeyService.authenticate(apiKey);
                    if(key!=null && key.getTenantId()!=null && !key.getTenantId().isBlank()){
                        req.setAttribute(com.crawler.flow.core.service.ApiKeyService.REQUEST_TENANT,key.getTenantId());
                        audit.record("api-key:"+key.getName(),"API只读查询",path,"GET "+path,req.getRemoteAddr());
                        return true;
                    }
                    json(resp,401,"API Key 无效或已禁用"); return false;
                }catch(com.crawler.flow.core.service.ApiKeyService.RateLimitException e){
                    json(resp,429,e.getMessage()); return false;
                }
            }
            if(isApi(path)){ json(resp,401,"未登录"); }
            else resp.sendRedirect("/login.html");
            return false;
        }
        Object route=req.getAttribute(org.springframework.web.servlet.HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
        String method=req.getMethod();
        boolean safeMethod="GET".equalsIgnoreCase(method)||"HEAD".equalsIgnoreCase(method);
        String routePath=Objects.toString(route,path);
        if((!safeMethod||csrfSensitiveRead(path,method)||csrfSensitiveRead(routePath,method))
                && !CsrfGuard.allowed(req)){
            json(resp,403,"请求来源校验失败");return false;
        }
        if((isAdminPath(path)||isAdminPath(routePath)) && !"admin".equals(role)){
            json(resp,403,"需要管理员权限"); return false;
        }
        String tenant=Objects.toString(session.getAttribute(SESSION_TENANT),"default");
        // The legacy audit table has no tenant column; only the default-tenant system admin may read it.
        if((path.equals("/auth/audit")||"/auth/audit".equals(String.valueOf(route)))&&!"default".equals(tenant)){
            json(resp,403,"需要系统管理员权限");return false;
        }
        String permission=Capability.of(path,req.getMethod());
        // 使用 Spring 实际匹配的路径模板复核响应查看权限，避免受路径编码和矩阵参数影响。
        Object pattern=req.getAttribute(org.springframework.web.servlet.HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
        if(pattern!=null && "trace".equals(Capability.of(pattern.toString(),req.getMethod())))permission="trace";
        if(permission!=null && !"admin".equals(role)){
            Set<String> grants=policy==null?WorkspacePolicy.defaults(role):policy.grants(tenant,role);
            if(!grants.contains(permission) || path.startsWith("/crawler/debug/") && !grants.contains("run")){
                json(resp,403,"当前角色无权执行此操作");return false;
            }
        }
        if(recorder!=null)recorder.before(req,tenant,user,path);
        return true;
    }
    @Override public void afterCompletion(HttpServletRequest req,HttpServletResponse resp,Object handler,Exception ex){
        if(!enabled) return;
        String path=req.getRequestURI();
        if(ex!=null||resp.getStatus()>=400)return;
        if(recorder!=null)recorder.after(req);
        if(!isMutating(path,req.getMethod()) && (Capability.of(path,req.getMethod())==null || "GET".equals(req.getMethod())))return;
        HttpSession session=req.getSession(false);
        String user=session==null?"":String.valueOf(session.getAttribute(SESSION_USER));
        String target=firstNonBlank((String)req.getAttribute("gf-audit-target"),req.getParameter("id"),req.getParameter("name"),req.getParameter("username"));
        audit.record(user,actionName(path),target,req.getMethod()+" "+path,req.getRemoteAddr());
    }
    /** Shared HTTP/filter allowlist, limited to unambiguous public asset paths. */
    public static boolean isPublicStaticResource(String path,String method){
        if(path==null||!("GET".equals(method)||"HEAD".equals(method))
                ||path.contains("..")||path.contains("%")||path.contains(";")||path.contains("\\"))return false;
        return path.startsWith("/css/")||path.startsWith("/js/")||path.startsWith("/resources/")||path.equals("/favicon.ico");
    }
    private static boolean isAdminPath(String path){
        return path.startsWith("/auth/users")||path.startsWith("/auth/audit")||path.equals("/crawler/workspace/monitor");
    }
    private static boolean csrfSensitiveRead(String path,String method){
        // The legacy audit classifier uses prefixes which also match harmless read endpoints.
        if(path.equals("/crawler/run-history")||path.equals("/crawler/api-keys")
                ||path.matches("/crawler/export-tasks(?:/[^/]+)?"))return false;
        return isMutating(path,method);
    }
    static boolean isMutating(String path,String method){
        if(path.equals("/crawler/data-center/quality-rule")) return !"GET".equalsIgnoreCase(method);
        if(path.startsWith("/platform")) return !"GET".equalsIgnoreCase(method);
        return isMutating(path);
    }
    static boolean isMutating(String path){
        for(String m:MUTATING) if(path.startsWith(m)) return true;
        if(path.startsWith("/crawler/executions/") && (path.endsWith("/resume")||path.endsWith("/pause")
            ||path.endsWith("/unpause")||path.endsWith("/cancel"))) return true;
        return false;
    }
    /** API Key 只读放行的数据出口 GET 路径 */
    static boolean isApiKeyReadable(String path){
        return path.matches("/crawler/executions/[^/]+/outputs(\\.csv|\\.jsonl)?")
            || path.matches("/crawler/flows/[^/]+/outputs(\\.csv|\\.jsonl)?");
    }
    static boolean isApi(String path){
        return path.startsWith("/crawler")||path.startsWith("/dashboard")||path.startsWith("/datasource")
            ||path.startsWith("/rest")||path.startsWith("/auth")||path.startsWith("/alerts")
            ||path.startsWith("/selector-health")||path.startsWith("/templates")||path.startsWith("/ai")
            ||path.startsWith("/platform");
    }
    static String actionName(String path){
        if(path.equals("/crawler/data-center/quality-rule")) return "保存质量规则";
        if(path.startsWith("/platform")) return "平台操作";
        if(path.endsWith("/restore")) return "恢复流程";
        if(path.endsWith("/organize")) return "调整分组";
        if(path.contains("/save")) return "保存";
        if(path.contains("/remove")) return "删除";
        if(path.contains("/start")) return "启动调度";
        if(path.contains("/stop")) return "停止调度";
        if(path.contains("/run")) return "运行流程";
        if(path.contains("/copy")) return "复制流程";
        if(path.contains("/import")) return "导入流程";
        if(path.contains("/cron")) return "修改Cron";
        if(path.contains("/rollback")) return "版本回滚";
        if(path.contains("/test")) return "测试数据源";
        if(path.contains("/enable")) return "启停代理";
        if(path.contains("/ack")) return "确认告警";
        return "写操作";
    }
    private static String firstNonBlank(String... vs){
        for(String v:vs) if(v!=null&&!v.isBlank()) return v;
        return "";
    }
    private static void json(HttpServletResponse resp,int status,String msg) throws Exception{
        resp.setStatus(status); resp.setContentType("application/json;charset=UTF-8");
        resp.getWriter().write("{\"code\":"+status+",\"message\":\""+msg+"\"}");
    }
}
