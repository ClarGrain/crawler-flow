package com.crawler.flow.core.service;

import java.lang.reflect.Proxy;
import java.util.*;
import com.crawler.flow.core.model.ProxyConfig;
import com.crawler.flow.core.repository.ProxyConfigRepository;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ProxyValidationTest {
    private static ProxyConfig model(Integer port,String protocol) {
        var c=new ProxyConfig();
        c.setHost("example.invalid");c.setPort(port);c.setProtocol(protocol);
        return c;
    }
    private final Map<String,ProxyConfig> data=new LinkedHashMap<>();
    private final ProxyPoolService pool=new ProxyPoolService((ProxyConfigRepository)Proxy.newProxyInstance(
        ProxyConfigRepository.class.getClassLoader(),new Class[]{ProxyConfigRepository.class},(proxy,method,args)->{
            switch (method.getName()) {
                case "findAll": return List.copyOf(data.values());
                case "findByEnabledOrderByCreateDateAsc": return data.values().stream().filter(p->"1".equals(p.getEnabled())).toList();
                case "findById": return Optional.ofNullable(data.get(args[0]));
                case "save":
                    var config=(ProxyConfig)args[0];data.put(config.getId(),config);return config;
                default:throw new UnsupportedOperationException(method.getName());
            }
        }));

    @Test void invalidCreatesAndEditsCannotReachStorage() {
        for (Integer port:Arrays.asList(null,-1,0,65536))
            assertThrows(IllegalArgumentException.class,()->pool.save(model(port,"http")));
        assertThrows(IllegalArgumentException.class,()->pool.save(model(123,"bogus")));
        assertTrue(data.isEmpty());
        for (int port:List.of(1,65535)) {
            var saved=pool.save(model(port," HTTPS "));
            assertEquals("https",saved.getProtocol());
            var change=model(0,"http");change.setId(saved.getId());
            assertThrows(IllegalArgumentException.class,()->pool.save(change));
            assertEquals(port,saved.getPort());
        }
        assertEquals("http",pool.save(model(8080,"")).getProtocol());
        assertNotNull(pool.save(model(1080,"socks5")));
    }

    @Test void legacyInvalidProxyIsVisibleButNotUsable() {
        var bad=model(0,"http");bad.setId("old");data.put("old",bad);
        assertTrue(pool.globalPool().isEmpty());
        assertEquals("invalid",new ProxyHealthService(pool).listWithHealth().get(0).get("health"));
        assertEquals("0",pool.setEnabled("old",false).getEnabled());
        assertThrows(IllegalArgumentException.class,()->pool.setEnabled("old",true));
        assertEquals("0",bad.getEnabled());
        assertNull(ProxyPoolService.parse("http://example.invalid:0"));
        assertNull(ProxyPoolService.parse("bogus://example.invalid:1234"));
        assertNotNull(ProxyPoolService.parse("socks5://example.invalid:65535"));
    }
}
