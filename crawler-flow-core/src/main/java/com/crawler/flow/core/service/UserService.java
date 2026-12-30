package com.crawler.flow.core.service;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
/**
 * 多用户与角色（admin/editor/viewer）。密码用 JDK 内置 PBKDF2-HmacSHA256（无第三方依赖），
 * 存储格式 pbkdf2$迭代次数$saltBase64$hashBase64。
 */
@Service
public class UserService {
    public static final Set<String> ROLES=Set.of("admin","editor","operator","viewer");
    private static final int ITERATIONS=120000, KEY_BITS=256, SALT_BYTES=16;
    private final JdbcTemplate jdbc;
    public static final String SESSION_VERSION="sessionVersion";
    private static Long sessionVersion(Map<String,Object> row){
        Object value=row.get(SESSION_VERSION);
        return value instanceof Number number?number.longValue():null;
    }
    private static Map<String,Object> identity(Map<String,Object> row){
        Map<String,Object> result=new LinkedHashMap<>();
        result.put("username",row.get("username"));result.put("role",row.get("role"));
        Object tenant=row.get("tenantId");
        result.put("tenantId",tenant==null||String.valueOf(tenant).isBlank()
            ?PlatformService.DEFAULT_TENANT:String.valueOf(tenant));
        return result;
    }
    /** Re-read account state for each protected request and reject every pre-disable login. */
    public Map<String,Object> sessionIdentity(String username,Object version){
        if(username==null||!(version instanceof Number expected))return null;
        List<Map<String,Object>> rows=jdbc.queryForList(
            "select username,role,enabled,tenant_id as tenantId,session_version as sessionVersion from sp_user where username=?",username);
        if(rows.isEmpty()||!"1".equals(String.valueOf(rows.get(0).get("enabled")))
                ||!Objects.equals(expected.longValue(),sessionVersion(rows.get(0))))return null;
        return identity(rows.get(0));
    }
    public UserService(JdbcTemplate jdbc){this.jdbc=jdbc;}

    public static String hashPassword(String password){
        try{
            byte[] salt=new byte[SALT_BYTES]; new SecureRandom().nextBytes(salt);
            byte[] hash=pbkdf2(password,salt,ITERATIONS);
            return "pbkdf2$"+ITERATIONS+"$"+Base64.getEncoder().encodeToString(salt)
                +"$"+Base64.getEncoder().encodeToString(hash);
        }catch(Exception e){throw new IllegalStateException(e);}
    }
    public static boolean verifyPassword(String password,String stored){
        try{
            if(password==null||stored==null) return false;
            String[] p=stored.split("\\$");
            if(p.length!=4||!"pbkdf2".equals(p[0])) return false;
            byte[] salt=Base64.getDecoder().decode(p[2]);
            byte[] expect=Base64.getDecoder().decode(p[3]);
            byte[] actual=pbkdf2(password,salt,Integer.parseInt(p[1]));
            return MessageDigest.isEqual(expect,actual);
        }catch(Exception e){return false;}
    }
    private static byte[] pbkdf2(String password,byte[] salt,int iterations) throws Exception{
        PBEKeySpec spec=new PBEKeySpec(password.toCharArray(),salt,iterations,KEY_BITS);
        return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
    }
    public long count(){
        Long n=jdbc.queryForObject("select count(*) from sp_user",Long.class);
        return n==null?0:n;
    }
    /** 首次启动初始化默认管理员（已有用户则跳过），返回是否创建。 */
    public boolean ensureAdmin(String username,String password){
        if(count()>0) return false;
        create(username,password,"admin");
        return true;
    }
    public void create(String username,String password,String role){
        create(username,password,role,PlatformService.DEFAULT_TENANT);
    }
    public void create(String username,String password,String role,String tenantId){
        if(username==null||username.isBlank()) throw new IllegalArgumentException("用户名不能为空");
        if(password==null||password.length()<6) throw new IllegalArgumentException("密码至少 6 位");
        if(!ROLES.contains(role)) throw new IllegalArgumentException("角色不合法: "+role);
        String tenant=tenantId==null||tenantId.isBlank()?PlatformService.DEFAULT_TENANT:tenantId.trim();
        if(!PlatformService.isValidTenantCode(tenant)) throw new IllegalArgumentException("租户编码不合法: "+tenantId);
        Integer dup=jdbc.queryForObject("select count(*) from sp_user where username=?",Integer.class,username.trim());
        if(dup!=null&&dup>0) throw new IllegalArgumentException("用户已存在: "+username);
        jdbc.update("insert into sp_user(id,username,password_hash,role,enabled,tenant_id,create_date) values(?,?,?,?,'1',?,now())",
            UUID.randomUUID().toString().replace("-",""),username.trim(),hashPassword(password),role,tenant);
    }
    /** 校验登录，成功返回 {username,role,tenantId}，失败返回 null。 */
    public Map<String,Object> authenticate(String username,String password){
        if(username==null) return null;
        List<Map<String,Object>> rows=jdbc.queryForList(
            "select username,password_hash as hash,role,enabled,tenant_id as tenantId,session_version as sessionVersion from sp_user where username=?",username.trim());
        if(rows.isEmpty()) return null;
        Map<String,Object> u=rows.get(0);
        if(!"1".equals(String.valueOf(u.get("enabled")))) return null;
        Long version=sessionVersion(u);
        if(version==null)return null;
        if(!verifyPassword(password,(String)u.get("hash"))) return null;
        jdbc.update("update sp_user set last_login=now() where username=?",username.trim());
        Map<String,Object> r=identity(u);
        r.put(SESSION_VERSION,version);
        return r;
    }
    public List<Map<String,Object>> list(){return list(null);}
    /** Null scope is reserved for system administration. */
    public List<Map<String,Object>> list(String tenant){
        String sql="select username,role,enabled,tenant_id as tenantId,create_date as createDate,last_login as lastLogin from sp_user";
        return tenant==null ? jdbc.queryForList(sql+" order by create_date")
            : jdbc.queryForList(sql+" where coalesce(tenant_id,'default')=? order by create_date",tenant);
    }
    private int updateScoped(String sql,String tenant,Object value,String username){
        return tenant==null ? jdbc.update(sql+" where username=?",value,username)
            : jdbc.update(sql+" where username=? and coalesce(tenant_id,'default')=?",value,username,tenant);
    }
    /** Production boot must never accept the demo administrator password. */
    public boolean hasDefaultAdminPassword(){
        return jdbc.queryForList("select password_hash from sp_user where role='admin'",String.class)
            .stream().anyMatch(hash->verifyPassword("admin123",hash));
    }
    public void updateRole(String username,String role){updateRole(username,role,null);}
    public void updateRole(String username,String role,String tenant){
        if(!ROLES.contains(role)) throw new IllegalArgumentException("角色不合法: "+role);
        if(updateScoped("update sp_user set role=?",tenant,role,username)==0)
            throw new IllegalArgumentException("用户不存在: "+username);
    }
    public void setEnabled(String username,boolean enabled){setEnabled(username,enabled,null);}
    public void setEnabled(String username,boolean enabled,String tenant){
        String sql=enabled?"update sp_user set enabled=?"
            :"update sp_user set enabled=?,session_version=session_version+1";
        if(updateScoped(sql,tenant,enabled?"1":"0",username)==0)
            throw new IllegalArgumentException("用户不存在: "+username);
    }
    public void resetPassword(String username,String password){resetPassword(username,password,null);}
    public void resetPassword(String username,String password,String tenant){
        if(password==null||password.length()<6) throw new IllegalArgumentException("密码至少 6 位");
        if(updateScoped("update sp_user set password_hash=?,session_version=session_version+1",tenant,hashPassword(password),username)==0)
            throw new IllegalArgumentException("用户不存在: "+username);
    }
}
