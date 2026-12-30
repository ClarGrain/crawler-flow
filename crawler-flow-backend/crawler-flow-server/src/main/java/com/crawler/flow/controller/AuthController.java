package com.crawler.flow.controller;
import java.util.*;
import jakarta.servlet.http.*;
import com.crawler.flow.core.service.*;
import com.crawler.flow.security.AuthInterceptor;
import com.crawler.flow.security.LoginAttemptLimiter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.*;
/** 登录/登出/当前用户 + 管理员用户管理与审计查询。 */
@RestController
@RequestMapping("/auth")
public class AuthController {
    @org.springframework.beans.factory.annotation.Autowired private WorkspacePolicy policy;
    private final UserService users; private final AuditService audit;
    private final LoginAttemptLimiter loginAttempts=new LoginAttemptLimiter();
    @Value("${crawler.auth.enabled:true}") private boolean authEnabled=true;
    @Value("${crawler.production.enabled:false}") private boolean production;
    public AuthController(UserService users,AuditService audit){this.users=users;this.audit=audit;}

    @PostMapping("/login")
    public Map<String,Object> login(@RequestBody Map<String,String> body,HttpServletRequest req){
        String username=body.get("username"), ip=req.getRemoteAddr();
        loginAttempts.acquire(ip,username);
        Map<String,Object> u=users.authenticate(username,body.get("password"));
        if(u==null){
            audit.record(body.getOrDefault("username",""),"登录失败","","",req.getRemoteAddr());
            throw new IllegalArgumentException("用户名或密码错误");
        }
        loginAttempts.success(ip,username);
        // Never reuse a pre-authentication session identifier.
        HttpSession s=req.getSession(true);
        req.changeSessionId();
        s.setAttribute(AuthInterceptor.SESSION_VERSION,u.remove(UserService.SESSION_VERSION));
        s.setAttribute(AuthInterceptor.SESSION_USER,u.get("username"));
        s.setAttribute(AuthInterceptor.SESSION_ROLE,u.get("role"));
        Object tenant=u.get("tenantId");
        s.setAttribute(AuthInterceptor.SESSION_TENANT,
            tenant==null||String.valueOf(tenant).isBlank()?"default":String.valueOf(tenant));
        audit.record((String)u.get("username"),"登录","","",req.getRemoteAddr());
        return u;
    }
    @PostMapping("/logout")
    public Map<String,Object> logout(HttpServletRequest req){
        HttpSession s=req.getSession(false);
        String user=s==null?"":String.valueOf(s.getAttribute(AuthInterceptor.SESSION_USER));
        if(s!=null) s.invalidate();
        audit.record(user,"登出","","",req.getRemoteAddr());
        return Map.of("ok",true);
    }
    @GetMapping("/me")
    public Map<String,Object> me(HttpServletRequest req){
        Map<String,Object> r=new LinkedHashMap<>();
        r.put("authEnabled",authEnabled);
        HttpSession s=req.getSession(false);
        r.put("username",s==null?null:s.getAttribute(AuthInterceptor.SESSION_USER));
        r.put("role",s==null?null:s.getAttribute(AuthInterceptor.SESSION_ROLE));
        Object tenant=s==null?null:s.getAttribute(AuthInterceptor.SESSION_TENANT);
        r.put("tenantId",tenant==null||String.valueOf(tenant).isBlank()?"default":String.valueOf(tenant));
        r.put("permissions",!authEnabled ? WorkspacePolicy.ACTIONS :
            policy.grants(String.valueOf(r.get("tenantId")),Objects.toString(r.get("role"),"viewer")));
        return r;
    }
    @GetMapping("/users") public List<Map<String,Object>> listUsers(HttpServletRequest req){ return users.list(userManagementScope(req)); }
    @PostMapping("/users")
    public Map<String,Object> createUser(@RequestBody Map<String,String> b,HttpServletRequest req){
        String tenant=b.get("tenantId")!=null?b.get("tenantId"):b.get("tenant");
        if(tenant==null||tenant.isBlank()){
            HttpSession s=req.getSession(false);
            Object t=s==null?null:s.getAttribute(AuthInterceptor.SESSION_TENANT);
            tenant=t==null?"default":String.valueOf(t);
        }
        String scope=userManagementScope(req);
        if(scope!=null && !scope.equals(tenant)) throw new IllegalArgumentException("不能为其他租户创建用户");
        validatePassword(b.get("password"));
        users.create(b.get("username"),b.get("password"),b.getOrDefault("role","viewer"),tenant);
        audit.record(current(req),"新建用户",b.get("username"),
            "role="+b.get("role")+",tenant="+tenant,req.getRemoteAddr());
        return Map.of("ok",true);
    }
    @PostMapping("/users/role")
    public Map<String,Object> userRole(@RequestBody Map<String,String> b,HttpServletRequest req){
        users.updateRole(b.get("username"),b.get("role"),userManagementScope(req));
        audit.record(current(req),"修改角色",b.get("username"),"role="+b.get("role"),req.getRemoteAddr());
        return Map.of("ok",true);
    }
    @PostMapping("/users/enabled")
    public Map<String,Object> userEnabled(@RequestBody Map<String,Object> b,HttpServletRequest req){
        boolean en=Boolean.TRUE.equals(b.get("enabled"));
        users.setEnabled(String.valueOf(b.get("username")),en,userManagementScope(req));
        audit.record(current(req),en?"启用用户":"禁用用户",String.valueOf(b.get("username")),"",req.getRemoteAddr());
        return Map.of("ok",true);
    }
    @PostMapping("/users/password")
    public Map<String,Object> userPassword(@RequestBody Map<String,String> b,HttpServletRequest req){
        validatePassword(b.get("password"));
        users.resetPassword(b.get("username"),b.get("password"),userManagementScope(req));
        audit.record(current(req),"重置密码",b.get("username"),"",req.getRemoteAddr());
        return Map.of("ok",true);
    }
    @GetMapping("/audit")
    public Map<String,Object> auditList(@RequestParam(defaultValue="1") int page,
            @RequestParam(defaultValue="20") int size,@RequestParam(required=false) String keyword,HttpServletRequest req){
        if(userManagementScope(req)!=null)throw new IllegalArgumentException("需要系统管理员权限");
        return audit.list(page,size,keyword);
    }
    private void validatePassword(String password){
        if(production&&(password==null||password.length()<12))throw new IllegalArgumentException("生产模式密码至少 12 字符");
    }
    private String userManagementScope(HttpServletRequest req){
        HttpSession session=req.getSession(false);
        if(!authEnabled) return null;
        if(session==null || !"admin".equals(session.getAttribute(AuthInterceptor.SESSION_ROLE)))
            throw new IllegalArgumentException("需要管理员权限");
        String scope=Objects.toString(session.getAttribute(AuthInterceptor.SESSION_TENANT),"");
        if(scope.isBlank())throw new IllegalArgumentException("租户身份缺失");
        return "default".equals(scope)?null:scope;
    }
    static String current(HttpServletRequest req){
        HttpSession s=req.getSession(false);
        Object u=s==null?null:s.getAttribute(AuthInterceptor.SESSION_USER);
        return u==null?"":String.valueOf(u);
    }
}
