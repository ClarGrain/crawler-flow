package com.crawler.flow.core.service;

import java.lang.reflect.Proxy;
import java.util.*;
import com.crawler.flow.core.model.*;
import com.crawler.flow.core.repository.*;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Page;
import org.springframework.jdbc.core.JdbcTemplate;
import static org.junit.jupiter.api.Assertions.*;

/** Synthetic fixtures only: no external request or production credentials. */
class CredentialSelectorTenantIsolationTest {
    private final Map<String,Credential> credentials=new LinkedHashMap<>();
    private final List<String> alertTenants=new ArrayList<>();
    private final CredentialRepository repository=(CredentialRepository)Proxy.newProxyInstance(
        CredentialRepository.class.getClassLoader(),new Class<?>[]{CredentialRepository.class},
        (proxy,method,args)->switch(method.getName()){
            case "findByIdAndTenantId" -> credentials.values().stream().filter(c->c.getId().equals(args[0])&&c.getTenantId().equals(args[1])).findFirst();
            case "findByNameAndTenantId" -> credentials.values().stream().filter(c->c.getName().equals(args[0])&&c.getTenantId().equals(args[1])).findFirst();
            case "findAllByTenantIdOrderByCreateDateAsc" -> credentials.values().stream().filter(c->c.getTenantId().equals(args[0])).toList();
            case "save" -> {Credential c=(Credential)args[0];credentials.put(c.getId(),c);yield c;}
            case "delete" -> {credentials.remove(((Credential)args[0]).getId());yield null;}
            default -> throw new AssertionError("Unscoped repository access: "+method.getName());
        });
    private final JdbcTemplate jdbc=new JdbcTemplate(){
        @Override public <T>T queryForObject(String sql,Class<T> type,Object...args){
            assertTrue(sql.contains("tenant_id"));return type.cast(0);
        }
        @Override public int update(String sql,Object...args){
            assertTrue(sql.contains("tenant_id"));alertTenants.add((String)args[args.length-1]);return 1;
        }
    };
    private final CredentialService service=new CredentialService(repository,new CredentialCrypto("test-only-key"),jdbc);
    private String create(String tenant,String name,String value){
        return (String)service.save(null,name,"cookie","example.test",value,null,null,null,null,null,null,tenant).get("id");
    }

    @Test void credentialNamesAndRuntimeReferencesAreTenantScoped() {
        String a=create("a","same","session=a");
        String b=create("b","same","session=b");
        assertEquals(1,service.listMasked("a").size());
        assertEquals(a,service.listMasked("a").get(0).get("id"));
        assertTrue(service.listMasked("default").isEmpty());
        assertEquals("session=a",service.resolveHeaders("same","flow","https://example.test/","a").get("Cookie"));
        assertEquals("session=b",service.resolveHeaders("same","flow","https://example.test/","b").get("Cookie"));
        assertThrows(IllegalArgumentException.class,()->service.resolveHeaders(b,"flow","https://example.test/","a"));
        assertThrows(IllegalStateException.class,()->service.resolveHeaders(a,"flow","https://other.test/","a"));
        assertThrows(IllegalStateException.class,()->service.resolveHeaders(a,"flow",null,"a"));
    }

    @Test void foreignMutationAndProbeAreRejectedBeforeSideEffects() {
        String id=create("owner","protected","session=synthetic");
        assertThrows(IllegalArgumentException.class,()->service.remove(id,"foreign"));
        assertThrows(IllegalArgumentException.class,()->service.setEnabled(id,false,"foreign"));
        assertThrows(IllegalArgumentException.class,()->service.save(id,"protected","cookie",null,"other",null,null,null,null,null,null,"foreign"));
        assertThrows(IllegalArgumentException.class,()->service.probe(id,"foreign"));
        assertEquals("1",credentials.get(id).getEnabled());
        service.remove(id,"owner");assertFalse(credentials.containsKey(id));
    }

    @Test void expiryAlertsAndImportPreviewAreScoped() {
        String id=create("a","belongs-to-a","session=synthetic");
        credentials.get(id).setExpiresAt(new Date(0));
        assertEquals(0,service.expirySummary("b").get("expiredCount"));
        assertEquals(1,service.expirySummary("a").get("expiredCount"));
        assertEquals(List.of("a"),alertTenants);
        FlowTransferService transfer=new FlowTransferService(repository);
        Map<String,Object> input=Map.of("name","flow","xml","<x><JsonProperty>{\"credential\":\"belongs-to-a\"}</JsonProperty></x>");
        for(String tenant:List.of("a","b")){
            try(var scope=DataSourceExecutionScope.request(tenant)){
                List<?> refs=(List<?>)transfer.importPreview(input).get("credentialRefs");
                assertEquals(1,refs.size());
                assertEquals(tenant.equals("a"),((Map<?,?>)refs.get(0)).get("exists"));
            }
        }
    }

    @Test void selectorManualAndReadEndpointsOnlyUseScopedQueries() {
        CrawlerFlow flow=new CrawlerFlow("flow-a","a");
        flow.setXml("<mxGraphModel><root>"+SelectorHealthTest.cell(2,"提取","{\"shape\":\"render\",\"render-url\":\"https://example.test/?q=${q}\",\"render-wait-selector\":\".card\"}")+"</root></mxGraphModel>");
        CrawlerFlowRepository flows=(CrawlerFlowRepository)Proxy.newProxyInstance(CrawlerFlowRepository.class.getClassLoader(),
            new Class<?>[]{CrawlerFlowRepository.class},(p,m,a)->switch(m.getName()){
                case "findAllInTenant" -> "a".equals(a[0])?List.of(flow):List.of();
                case "findInTenant" -> "a".equals(a[1])&&"flow-a".equals(a[0])?Optional.of(flow):Optional.empty();
                case "tenantOfFlow" -> Optional.of("a");
                default -> throw new AssertionError("Unexpected query: "+m.getName());
            });
        SelectorHealthRecordRepository records=(SelectorHealthRecordRepository)Proxy.newProxyInstance(SelectorHealthRecordRepository.class.getClassLoader(),
            new Class<?>[]{SelectorHealthRecordRepository.class},(p,m,a)->switch(m.getName()){
                case "countTenant" -> {assertEquals("a",a[0]);yield 0L;}
                case "searchTenant" -> {assertEquals("a",a[0]);yield Page.empty();}
                case "recentMatchCounts","findByFlowIdOrderByCreateDateDesc" -> List.of();
                case "save" -> a[0];
                default -> throw new AssertionError("Unexpected query: "+m.getName());
            });
        AlertRecordRepository alerts=(AlertRecordRepository)Proxy.newProxyInstance(AlertRecordRepository.class.getClassLoader(),
            new Class<?>[]{AlertRecordRepository.class},(p,m,a)->{
                assertEquals("countTenant",m.getName());assertEquals("a",a[0]);return 0L;
            });
        SelectorHealthService health=new SelectorHealthService(flows,records,alerts);
        assertThrows(IllegalArgumentException.class,()->health.checkFlow("flow-a","MANUAL","b"));
        assertEquals(0,health.checkAll("b","MANUAL").get("flows"));
        assertEquals(1,health.checkAll("a","MANUAL").get("flows"));
        assertEquals("SKIPPED",health.checkFlow("flow-a","MANUAL","a").get(0).getStatus());
        assertTrue(health.flowOverview("b").isEmpty());
        assertEquals(1,health.flowOverview("a").size());
        assertTrue(health.history(null,null,1,10,"a").isEmpty());
        assertEquals(0L,health.summary("a").get("todayChecks"));
    }
}
