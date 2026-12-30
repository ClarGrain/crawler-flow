package com.crawler.flow.core.service;

import java.lang.ref.*;
import java.util.*;
import com.crawler.flow.context.CrawlerContext;

/** Trusted execution identity is separate from expressions and mutable context variables. */
public final class DataSourceExecutionScope {
    private DataSourceExecutionScope(){}
    private static final ThreadLocal<String> REQUEST=new ThreadLocal<>();
    private static final ReferenceQueue<CrawlerContext> RECLAIMED=new ReferenceQueue<>();
    private static final Map<IdentityReference,String> CONTEXTS=new HashMap<>();
    private static final class IdentityReference extends WeakReference<CrawlerContext> {
        private final int hash;
        IdentityReference(CrawlerContext context,boolean retained){super(context,retained?RECLAIMED:null);hash=System.identityHashCode(context);}
        @Override public int hashCode(){return hash;}
        @Override public boolean equals(Object other){return this==other||other instanceof IdentityReference ref&&get()!=null&&get()==ref.get();}
    }
    private static String normalized(String tenant){return tenant==null||tenant.isBlank()?"default":tenant.trim();}
    public static RequestScope request(String tenant){
        String previous=REQUEST.get();REQUEST.set(normalized(tenant));return new RequestScope(previous);
    }
    public static String requestTenant(){return normalized(REQUEST.get());}
    public static final class RequestScope implements AutoCloseable {
        private final String previous;private boolean closed;
        private RequestScope(String previous){this.previous=previous;}
        @Override public void close(){if(closed)return;closed=true;if(previous==null)REQUEST.remove();else REQUEST.set(previous);}
    }
    private static void purge(){Reference<? extends CrawlerContext> ref;while((ref=RECLAIMED.poll())!=null)CONTEXTS.remove(ref);}
    public static synchronized void bind(CrawlerContext context,String tenant){
        Objects.requireNonNull(context,"context");purge();String value=normalized(tenant);
        IdentityReference key=new IdentityReference(context,false);
        String old=CONTEXTS.get(key);
        if(old!=null&&!old.equals(value))throw new IllegalArgumentException("执行租户上下文不可更改");
        CONTEXTS.put(new IdentityReference(context,true),value);
    }
    public static void captureRequest(CrawlerContext context){bind(context,requestTenant());}
    public static synchronized String tenant(CrawlerContext context){
        purge();String value=context==null?null:CONTEXTS.get(new IdentityReference(context,false));
        if(value==null)throw new IllegalStateException("执行未绑定可信租户上下文，已拒绝访问数据源或子流程");
        return value;
    }
    public static synchronized void release(CrawlerContext context){if(context!=null)CONTEXTS.remove(new IdentityReference(context,false));purge();}
}
