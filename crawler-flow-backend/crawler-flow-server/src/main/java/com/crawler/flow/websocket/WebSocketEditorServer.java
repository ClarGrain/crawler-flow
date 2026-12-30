package com.crawler.flow.websocket;

import java.util.*;
import java.util.concurrent.*;
import jakarta.servlet.http.HttpSession;
import jakarta.websocket.*;
import jakarta.websocket.server.ServerEndpoint;
import com.crawler.flow.core.Crawler;
import com.crawler.flow.core.service.DataSourceExecutionScope;
import com.crawler.flow.core.service.FlowDataSourceBoundary;
import com.crawler.flow.core.utils.CrawlerFlowUtils;
import com.crawler.flow.model.CrawlerWebSocketContext;
import com.crawler.flow.model.WebSocketEvent;
import org.springframework.stereotype.Component;
import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;

/** Authenticated, tenant-scoped editor execution with one active test per socket. */
@ServerEndpoint(value="/ws",configurator=DataSourceHandshakeConfigurator.class)
@Component
public class WebSocketEditorServer {
    public static Crawler crawler;
    public static volatile com.crawler.flow.security.SessionIdentity identities;
    public static FlowDataSourceBoundary sourceBoundary;
    public static volatile boolean authEnabled=true;
    public static volatile com.crawler.flow.core.service.WorkspacePolicy permissions;
    static void requireTestAccess(Session session,String tenant) {
        if(!authEnabled)return;
        if(!tenant.equals(authenticatedTenant(session)))throw new IllegalArgumentException("登录身份已变更");
        var http=(HttpSession)session.getUserProperties().get(DataSourceHandshakeConfigurator.HTTP_SESSION);
        String role=Objects.toString(http.getAttribute("GF_ROLE"),"");
        if(permissions==null || !permissions.grants(tenant,role).containsAll(Set.of("edit","run")))
            throw new IllegalArgumentException("测试流程需要编辑和运行权限");
    }
    private static final Map<String,CrawlerWebSocketContext> contexts=new ConcurrentHashMap<>();
    private static final ExecutorService tests=new ThreadPoolExecutor(4,4,0,TimeUnit.MILLISECONDS,
        new ArrayBlockingQueue<>(32),r->{var thread=new Thread(r,"crawler-editor-test");thread.setDaemon(true);return thread;},new ThreadPoolExecutor.AbortPolicy());
    static String authenticatedTenant(Session session){
        if(!authEnabled)return "default";
        Object value=session.getUserProperties().get(DataSourceHandshakeConfigurator.HTTP_SESSION);
        if(!(value instanceof HttpSession http))throw new IllegalArgumentException("测试连接未登录");
        try{
            if(identities==null||!identities.refresh(http))throw new IllegalArgumentException("登录已失效，请重新登录");
            if(http.getAttribute("GF_USER")==null||!Set.of("admin","editor").contains(Objects.toString(http.getAttribute("GF_ROLE"),"")))
                throw new IllegalArgumentException("当前角色不能运行编辑器草稿");
            return Objects.toString(http.getAttribute("GF_TENANT"),"default");
        }catch(IllegalStateException expired){throw new IllegalArgumentException("登录已失效，请重新登录");}
    }
    private static void reply(Session session,String type,String message){new CrawlerWebSocketContext(session).write(new WebSocketEvent<>(type,message));}
    @OnMessage public void onMessage(String message,Session session){
        final String tenant;
        try{tenant=authenticatedTenant(session);}
        catch(IllegalArgumentException denied){reply(session,"error",denied.getMessage());return;}
        final JSONObject event;
        try{event=JSON.parseObject(message);if(event==null)throw new IllegalArgumentException();}
        catch(Exception bad){reply(session,"error","消息格式不正确");return;}
        String type=event.getString("eventType");
        if("stop".equals(type)){
            var context=contexts.get(session.getId());if(context!=null&&tenant.equals(DataSourceExecutionScope.tenant(context)))context.requestStop("cancelled");return;
        }
        if(!"test".equals(type))return;
        String xml=event.getString("message");
        if(xml==null||xml.isBlank()||xml.length()>2000000){reply(session,"error","流程 XML 为空或超过 2MB 限制");return;}
        try{
            requireTestAccess(session,tenant);
            if(sourceBoundary==null||crawler==null)throw new IllegalStateException("测试服务尚未就绪");
            sourceBoundary.validate(tenant,xml);
        }catch(Exception denied){reply(session,"error",Objects.toString(denied.getMessage(),"流程配置不可用"));return;}
        var context=new CrawlerWebSocketContext(session);
        DataSourceExecutionScope.bind(context,tenant);
        if(contexts.putIfAbsent(session.getId(),context)!=null){DataSourceExecutionScope.release(context);reply(session,"error","已有测试正在运行，请等待完成或先停止");return;}
        try{
            tests.execute(()->{
                try(var request=DataSourceExecutionScope.request(tenant)){
                    // Validate again after queue wait, before any source connection or child flow can execute.
                    requireTestAccess(session,tenant);
                    sourceBoundary.validate(tenant,xml);
                    crawler.runWithTest(CrawlerFlowUtils.loadXMLFromString(xml),context);
                }catch(Exception e){context.write(new WebSocketEvent<>("error",Objects.toString(e.getMessage(),"测试失败")));}
                finally{context.write(new WebSocketEvent<>("finish",null));contexts.remove(session.getId(),context);DataSourceExecutionScope.release(context);}
            });
        }catch(RejectedExecutionException full){contexts.remove(session.getId(),context);DataSourceExecutionScope.release(context);reply(session,"error","测试队列已满，请稍后重试");}
    }
    @OnClose public void onClose(Session session){
        var context=contexts.remove(session.getId());if(context!=null)context.requestStop("cancelled");
    }
}
