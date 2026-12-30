package com.crawler.flow.security;

import java.time.Clock;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/** Bounded, per-instance protection from password guessing and bursts of expensive hashes. */
public final class LoginAttemptLimiter {
    static final long WINDOW_MS=60_000;
    static final int ACCOUNT_LIMIT=5, IP_LIMIT=30, MAX_KEYS=10_000;
    private record Window(long expires,int count){}
    private final Clock clock;
    private final Map<String,Window> windows=new HashMap<>();

    public LoginAttemptLimiter(){this(Clock.systemUTC());}
    LoginAttemptLimiter(Clock clock){this.clock=clock;}

    /** Reserve an attempt before hashing so concurrent requests cannot bypass the limit. */
    public synchronized void acquire(String remoteAddr,String username){
        long now=clock.millis();
        windows.entrySet().removeIf(entry->entry.getValue().expires<=now);
        String ip=ipKey(remoteAddr), account=accountKey(remoteAddr,username);
        Window a=windows.get(account), i=windows.get(ip);
        int added=(a==null?1:0)+(i==null?1:0);
        if((a!=null&&a.count>=ACCOUNT_LIMIT)||(i!=null&&i.count>=IP_LIMIT)||windows.size()+added>MAX_KEYS)
            throw new TooManyAttemptsException();
        increment(ip,i,now);
        increment(account,a,now);
    }

    public synchronized void success(String remoteAddr,String username){
        windows.remove(accountKey(remoteAddr,username));
        String ip=ipKey(remoteAddr);
        Window w=windows.get(ip);
        if(w!=null){
            if(w.count<=1) windows.remove(ip);
            else windows.put(ip,new Window(w.expires,w.count-1));
        }
    }

    private void increment(String key,Window w,long now){
        windows.put(key,w==null?new Window(now+WINDOW_MS,1):new Window(w.expires,w.count+1));
    }
    private static String ipKey(String addr){return "ip:"+String.valueOf(addr);}
    private static String accountKey(String addr,String username){
        String name=username==null?"":username.strip().toLowerCase(Locale.ROOT);
        return "account:"+String.valueOf(addr)+":"+name.substring(0,Math.min(128,name.length()));
    }

    public static final class TooManyAttemptsException extends RuntimeException {
        public TooManyAttemptsException(){super("登录尝试过于频繁，请稍后重试");}
    }
}
