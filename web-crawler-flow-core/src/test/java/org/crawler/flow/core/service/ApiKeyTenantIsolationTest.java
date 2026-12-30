package org.crawler.flow.core.service;

import java.lang.reflect.*;
import java.util.*;
import org.crawler.flow.core.model.ApiKey;
import org.crawler.flow.core.repository.ApiKeyRepository;
import org.springframework.jdbc.core.JdbcTemplate;

/** Tenant boundary only. No credentials, HTTP calls or running databases are used. */
class ApiKeyTenantIsolationTest {
    static void check(boolean condition,String reason){if(!condition)throw new AssertionError(reason);}
    static final class Store {
        final Map<String,ApiKey> keys=new LinkedHashMap<>();
        final Map<String,String> owners=new LinkedHashMap<>();
        final List<String> statements=new ArrayList<>();
        final JdbcTemplate jdbc=new JdbcTemplate(){
            @Override public void execute(String sql){statements.add(sql);}
            @Override public int update(String sql){
                statements.add(sql);
                keys.keySet().forEach(id->owners.putIfAbsent(id,"default"));
                return keys.size();
            }
            @Override public int update(String sql,Object...args){
                statements.add(sql);owners.put(String.valueOf(args[0]),String.valueOf(args[1]));return 1;
            }
            @Override public <T>List<T> queryForList(String sql,Class<T> type,Object...args){
                String owner=owners.get(String.valueOf(args[0]));
                return owner==null?List.of():List.of(type.cast(owner));
            }
        };
        final ApiKeyRepository repo=(ApiKeyRepository)Proxy.newProxyInstance(ApiKeyRepository.class.getClassLoader(),
            new Class<?>[]{ApiKeyRepository.class},(proxy,method,args)->switch(method.getName()){
                case "save" -> {ApiKey key=(ApiKey)args[0];keys.put(key.getId(),key);yield key;}
                case "findById" -> Optional.ofNullable(keys.get(String.valueOf(args[0])));
                case "findByKeyHash" -> keys.values().stream().filter(key->Objects.equals(key.getKeyHash(),args[0])).findFirst();
                case "findAll" -> new ArrayList<>(keys.values());
                case "findAllInTenant" -> keys.values().stream().filter(key->Objects.equals(args[0],owners.getOrDefault(key.getId(),"default"))).toList();
                default -> throw new UnsupportedOperationException(method.getName());
            });
        ApiKeyService service()throws Exception{
            ApiKeyService result=new ApiKeyService(repo);
            Field field=ApiKeyService.class.getDeclaredField("jdbc");field.setAccessible(true);field.set(result,jdbc);
            return result;
        }
        ApiKey legacy(String id,String tenant){
            ApiKey key=new ApiKey();key.setId(id);key.setName("sample");key.setKeyHash(ApiKeyService.hash("fixture-"+id));keys.put(id,key);
            if(tenant!=null)owners.put(id,tenant);return key;
        }
    }

    @org.junit.jupiter.api.Test
    void newKeysCarryTenantAndCrossTenantMutationIsRejected()throws Exception{
        Store store=new Store();ApiKeyService service=store.service();
        Map<String,Object> created=service.create("tenant-a","sample",600);
        String id=(String)created.get("id"),plain=(String)created.get("apiKey");
        check("tenant-a".equals(store.owners.get(id)),"new ownership must be persisted");
        check("tenant-a".equals(service.authenticate(plain).getTenantId()),"authenticated principal must contain tenant");
        check(service.list("default").isEmpty(),"default must not list another tenant key");
        check(service.list("tenant-a").size()==1,"owner must list its key");
        check(service.rotate("tenant-b",id)==null,"foreign rotate must not reveal a new key");
        check(!service.setEnabled("tenant-b",id,false),"foreign disable must not mutate key");
        check("1".equals(store.keys.get(id).getEnabled()),"foreign disable changed state");
        check(service.setEnabled("tenant-a",id,false),"owner may disable");
        check(service.authenticate(plain)==null,"disabled key must not authenticate");
        check(service.setEnabled("tenant-a",id,true),"owner may enable");
        Map<String,Object> rotated=service.rotate("tenant-a",id);
        check(service.authenticate(plain)==null,"rotation must invalidate the old key");
        check("tenant-a".equals(service.authenticate((String)rotated.get("apiKey")).getTenantId()),"rotation must retain tenant");
    }

    @org.junit.jupiter.api.Test
    void legacyKeysDefaultWithoutChangingExistingOwnership()throws Exception{
        Store store=new Store();store.legacy("legacy",null);store.legacy("assigned","tenant-b");
        ApiKeyService service=store.service();service.run(null);
        check("default".equals(store.owners.get("legacy")),"legacy key must migrate to default");
        check("tenant-b".equals(store.owners.get("assigned")),"migration must not overwrite explicit tenant");
        check("default".equals(service.authenticate("fixture-legacy").getTenantId()),"old key principal must be default");
        check(service.list("default").size()==1,"default listing must contain only legacy key");
        check(service.rotate("legacy")!=null,"old signature must retain default compatibility");
        check(service.rotate("assigned")==null,"old signature must not rotate assigned foreign key");
    }

    @org.junit.jupiter.api.Test
    void metadataViewNeverIncludesClearKeyOrHash()throws Exception{
        Store store=new Store();ApiKeyService service=store.service();
        var created=service.create("t","test",600);
        var metadata=service.list("t").get(0);
        check(!metadata.containsKey("apiKey")&&!metadata.containsKey("keyHash"),"listing exposed key material");
        check("t".equals(metadata.get("tenantId")),"metadata must identify its scope");
        check(ApiKeyService.REQUEST_TENANT.equals("GF_API_TENANT"),"request attribute contract changed");
        check(store.keys.containsKey(created.get("id")),"key was not persisted");
    }

    public static void main(String[] args)throws Exception{
        var tests=new ApiKeyTenantIsolationTest();
        tests.newKeysCarryTenantAndCrossTenantMutationIsRejected();
        tests.legacyKeysDefaultWithoutChangingExistingOwnership();
        tests.metadataViewNeverIncludesClearKeyOrHash();
        System.out.println("API key tenant isolation: 3 checks passed");
    }
}
