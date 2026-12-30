package org.crawler.flow.security;

import static org.junit.jupiter.api.Assertions.*;
import java.lang.reflect.Proxy;
import java.time.*;
import java.util.Map;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.Test;

class RequestSecurityTest {
    private static HttpServletRequest request(Map<String,String> headers){
        return (HttpServletRequest)Proxy.newProxyInstance(HttpServletRequest.class.getClassLoader(),
            new Class<?>[]{HttpServletRequest.class},(p,m,a)->switch(m.getName()){
                case "getHeader" -> headers.get(a[0]); case "getScheme" -> "https";
                case "getServerName" -> "flow.example.test"; case "getServerPort" -> 443;
                default -> null;
            });
    }
    @Test void sensitiveOperationsRequireSameOriginOrExplicitClientHeader(){
        assertTrue(CsrfGuard.allowed(request(Map.of("Sec-Fetch-Site","same-origin"))));
        assertTrue(CsrfGuard.allowed(request(Map.of("Origin","https://flow.example.test"))));
        assertTrue(CsrfGuard.allowed(request(Map.of("Referer","https://flow.example.test/editor.html"))));
        assertTrue(CsrfGuard.allowed(request(Map.of("X-Crawler-CSRF","1"))));
        assertFalse(CsrfGuard.allowed(request(Map.of())));
        assertFalse(CsrfGuard.allowed(request(Map.of("Origin","null","X-Crawler-CSRF","1"))));
        assertFalse(CsrfGuard.allowed(request(Map.of("Origin","https://flow.example.test:444"))));
        assertFalse(CsrfGuard.allowed(request(Map.of("Origin","http://flow.example.test"))));
        assertFalse(CsrfGuard.allowed(request(Map.of("Origin","https://flow.example.test.evil.test"))));
        assertFalse(CsrfGuard.allowed(request(Map.of("Sec-Fetch-Site","same-site","X-Crawler-CSRF","1"))));
        assertFalse(CsrfGuard.allowed(request(Map.of("Sec-Fetch-Site","cross-site","Referer","https://flow.example.test/x"))));
        assertFalse(CsrfGuard.allowed(request(Map.of("Sec-Fetch-Site","none"))));
    }
    private static class MutableClock extends Clock {
        long millis;
        @Override public long millis(){return millis;}
        @Override public Instant instant(){return Instant.ofEpochMilli(millis);}
        @Override public ZoneId getZone(){return ZoneOffset.UTC;}
        @Override public Clock withZone(ZoneId zone){return this;}
    }
    @Test void failuresHaveAccountAndIpBudgetsAndExpire(){
        MutableClock clock=new MutableClock();
        LoginAttemptLimiter limiter=new LoginAttemptLimiter(clock);
        for(int n=0;n<LoginAttemptLimiter.ACCOUNT_LIMIT;n++)limiter.acquire("ip1",n%2==0?"Editor":"EDITOR");
        assertThrows(LoginAttemptLimiter.TooManyAttemptsException.class,()->limiter.acquire("ip1","editor"));
        limiter.acquire("ip2","editor");
        clock.millis+=LoginAttemptLimiter.WINDOW_MS;
        limiter.acquire("ip1","editor");limiter.success("ip1","editor");
        for(int n=0;n<LoginAttemptLimiter.IP_LIMIT;n++)limiter.acquire("ip1","u"+n);
        assertThrows(LoginAttemptLimiter.TooManyAttemptsException.class,()->limiter.acquire("ip1","new"));
    }
}
