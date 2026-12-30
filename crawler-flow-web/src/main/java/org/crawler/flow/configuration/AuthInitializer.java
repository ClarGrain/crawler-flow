package org.crawler.flow.configuration;
import org.crawler.flow.core.service.UserService;
import org.slf4j.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.*;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
/** 首次启动（用户表为空）创建默认管理员，账号密码由环境变量 GF_ADMIN_USERNAME/GF_ADMIN_PASSWORD 配置。 */
@Component @Order(1)
public class AuthInitializer implements ApplicationRunner {
    private static final Logger log=LoggerFactory.getLogger(AuthInitializer.class);
    private final UserService users;
    @Value("${crawler.auth.enabled:true}") private boolean enabled;
    @Value("${crawler.auth.admin-username:admin}") private String adminUsername;
    @Value("${crawler.auth.admin-password:admin123}") private String adminPassword;
    @Value("${crawler.production.enabled:false}") private boolean production;
    @Value("${crawler.export.sign-secret:}") private String exportSecret;
    @Value("${crawler.credential.key:}") private String credentialKey;
    @Value("${spring.datasource.password:}") private String dbPassword;
    @Value("${server.servlet.session.cookie.secure:false}") private boolean secureCookie;
    @Value("${crawler.credential.allow-dev-key:false}") private boolean allowDevKey;
    public AuthInitializer(UserService users){this.users=users;}
    @Override public void run(ApplicationArguments args){
        if(production){
            // Fail closed instead of continuing with demo secrets or authentication disabled.
            validateProduction(enabled,secureCookie,allowDevKey,dbPassword,exportSecret,credentialKey);
            if(users.count()==0) requireAdminPassword(adminPassword);
            if(users.hasDefaultAdminPassword())
                throw new IllegalStateException("生产模式拒绝初始管理员密码；请先修改管理员密码");
            users.ensureAdmin(adminUsername,adminPassword);
            return;
        }
        if(!enabled){ log.info("鉴权已关闭（crawler.auth.enabled=false）"); return; }
        try{
            if(users.ensureAdmin(adminUsername,adminPassword))
                log.warn("已创建默认管理员账号 {}，请尽快登录修改密码（或用 GF_ADMIN_PASSWORD 预置）",adminUsername);
        }catch(Exception e){ log.warn("默认管理员初始化失败: {}",e.getMessage()); }
    }

    static void validateProduction(boolean authEnabled,boolean secureCookie,boolean allowDevKey,
            String dbPassword,String exportSecret,String credentialKey){
        if(!authEnabled)throw new IllegalStateException("生产模式必须启用身份验证");
        if(!secureCookie)throw new IllegalStateException("生产模式必须启用 HTTPS Secure 会话 Cookie");
        if(allowDevKey)throw new IllegalStateException("生产模式不允许临时开发凭据密钥");
        if(dbPassword==null||dbPassword.strip().length()<12)
            throw new IllegalStateException("生产模式需设置不少于 12 位的数据库密码");
        requireSecret(exportSecret,"GF_EXPORT_SECRET");
        requireSecret(credentialKey,"GF_CREDENTIAL_KEY");
        if(exportSecret.equals(credentialKey))throw new IllegalStateException("导出签名密钥与凭据加密密钥应独立");
    }
    private static void requireSecret(String value,String name){
        if(value==null||value.strip().length()<32)
            throw new IllegalStateException("生产模式需为 "+name+" 设置至少 32 字符的独立随机密钥");
    }
    static void requireAdminPassword(String password){
        if(password==null||password.length()<12||"admin123".equals(password))
            throw new IllegalStateException("生产模式首次启动需设置至少 12 字符的 GF_ADMIN_PASSWORD");
    }
}
