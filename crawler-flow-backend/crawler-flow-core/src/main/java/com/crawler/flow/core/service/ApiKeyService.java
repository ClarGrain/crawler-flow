package com.crawler.flow.core.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import com.crawler.flow.core.model.ApiKey;
import com.crawler.flow.core.repository.ApiKeyRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Read-only API keys with explicit tenant ownership.
 * Legacy keys belong to default. Clear keys are returned only at creation or rotation.
 */
@Service
@Order(5)
public class ApiKeyService implements ApplicationRunner {
    /** Set only by the API key authentication branch, never from client parameters. */
    public static final String REQUEST_TENANT="GF_API_TENANT";
    private static final String DEFAULT_TENANT="default";
    private final ApiKeyRepository repository;
    @Autowired(required=false) private JdbcTemplate jdbc;
    private final SecureRandom random=new SecureRandom();
    private final Map<String,long[]> rateWindows=new ConcurrentHashMap<>();
    private final Map<String,AtomicInteger> rateCounts=new ConcurrentHashMap<>();

    public ApiKeyService(ApiKeyRepository repository){this.repository=repository;}

    @Override public void run(ApplicationArguments args){
        if(jdbc==null)throw new IllegalStateException("API Key 租户归属存储未配置");
        jdbc.execute("""
            create table if not exists sp_api_key_owner (
              api_key_id varchar(32) primary key,tenant_id varchar(64) not null default 'default'
            )
            """);
        // Compatibility migration never changes a key already assigned to another tenant.
        jdbc.update("""
            insert ignore into sp_api_key_owner(api_key_id,tenant_id)
            select k.id,'default' from sp_api_key k left join sp_api_key_owner o on o.api_key_id=k.id
            where o.api_key_id is null
            """);
    }

    static String tenant(String value){
        String tenant=value==null||value.isBlank()?DEFAULT_TENANT:value.trim();
        if(tenant.length()>64)throw new IllegalArgumentException("租户标识过长");
        return tenant;
    }

    private String owner(ApiKey key){
        String owner=DEFAULT_TENANT;
        if(jdbc!=null){
            List<String> rows=jdbc.queryForList("select tenant_id from sp_api_key_owner where api_key_id=?",String.class,key.getId());
            if(!rows.isEmpty())owner=tenant(rows.get(0));
        }
        key.setTenantId(owner);
        return owner;
    }

    private ApiKey owned(String tenant,String id){
        ApiKey key=repository.findById(id).orElse(null);
        return key!=null&&tenant(tenant).equals(owner(key))?key:null;
    }

    @Transactional public Map<String,Object> create(String name,Integer rate){
        return create(DEFAULT_TENANT,name,rate);
    }

    @Transactional public Map<String,Object> create(String tenant,String name,Integer rate){
        String scope=tenant(tenant);
        if(jdbc==null&&!DEFAULT_TENANT.equals(scope))
            throw new IllegalStateException("API Key 租户归属存储不可用");
        ApiKey key=new ApiKey();
        key.setId(UUID.randomUUID().toString().replace("-",""));
        key.setName(name==null||name.isBlank()?"api-key":name.trim());
        String plain=generatePlain();
        key.setKeyHash(hash(plain));key.setEnabled("1");
        key.setRateLimitPerMin(rate==null||rate<=0?60:rate);
        key.setCreateDate(new Date());key.setTenantId(scope);
        repository.save(key);
        if(jdbc!=null)jdbc.update("insert into sp_api_key_owner(api_key_id,tenant_id) values(?,?)",key.getId(),scope);
        Map<String,Object> result=view(key);
        result.put("apiKey",plain);result.put("note","明文只显示一次，请妥善保存");
        return result;
    }

    @Transactional public Map<String,Object> rotate(String id){return rotate(DEFAULT_TENANT,id);}
    @Transactional public Map<String,Object> rotate(String tenant,String id){
        ApiKey key=owned(tenant,id);
        if(key==null)return null;
        String plain=generatePlain();
        key.setKeyHash(hash(plain));repository.save(key);
        rateWindows.remove(id);rateCounts.remove(id);
        Map<String,Object> result=view(key);
        result.put("apiKey",plain);result.put("note","明文只显示一次，旧 key 已失效");
        return result;
    }

    @Transactional public boolean setEnabled(String id,boolean enabled){return setEnabled(DEFAULT_TENANT,id,enabled);}
    @Transactional public boolean setEnabled(String tenant,String id,boolean enabled){
        ApiKey key=owned(tenant,id);
        if(key==null)return false;
        key.setEnabled(enabled?"1":"0");repository.save(key);
        return true;
    }

    public List<Map<String,Object>> list(){return list(DEFAULT_TENANT);}
    public List<Map<String,Object>> list(String tenant){
        String scope=tenant(tenant);
        List<ApiKey> keys=jdbc==null?repository.findAll():repository.findAllInTenant(scope);
        return keys.stream().filter(key->scope.equals(owner(key))).map(ApiKeyService::view).toList();
    }

    public static Map<String,Object> view(ApiKey key){
        Map<String,Object> result=new LinkedHashMap<>();
        result.put("id",key.getId());result.put("name",key.getName());
        result.put("tenantId",key.getTenantId());result.put("enabled","1".equals(key.getEnabled()));
        result.put("rateLimitPerMin",key.getRateLimitPerMin());
        result.put("createDate",key.getCreateDate());result.put("lastUsedDate",key.getLastUsedDate());
        return result;
    }

    /** Returns a verified key whose tenantId can be attached to the current request. */
    @Transactional public ApiKey authenticate(String plain){
        if(plain==null||plain.isBlank())return null;
        ApiKey key=repository.findByKeyHash(hash(plain.trim())).orElse(null);
        if(key==null||!"1".equals(key.getEnabled()))return null;
        owner(key);
        long minute=System.currentTimeMillis()/60000L;
        long[] window=rateWindows.computeIfAbsent(key.getId(),id->new long[]{minute});
        AtomicInteger count=rateCounts.computeIfAbsent(key.getId(),id->new AtomicInteger());
        synchronized(window){
            if(window[0]!=minute){window[0]=minute;count.set(0);}
            int limit=key.getRateLimitPerMin()==null||key.getRateLimitPerMin()<=0?60:key.getRateLimitPerMin();
            if(count.incrementAndGet()>limit)throw new RateLimitException("API Key 限速：每分钟最多 "+limit+" 次");
        }
        key.setLastUsedDate(new Date());repository.save(key);
        return key;
    }

    public static class RateLimitException extends RuntimeException {
        public RateLimitException(String message){super(message);}
    }

    private String generatePlain(){
        byte[] bytes=new byte[24];random.nextBytes(bytes);
        return "gf_"+Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
    public static String hash(String plain){
        try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(plain.getBytes(StandardCharsets.UTF_8)));}
        catch(java.security.NoSuchAlgorithmException e){throw new IllegalStateException(e);}
    }
}
