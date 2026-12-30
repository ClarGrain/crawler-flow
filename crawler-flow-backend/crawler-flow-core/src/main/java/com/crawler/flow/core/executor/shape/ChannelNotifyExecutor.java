package com.crawler.flow.core.executor.shape;
import java.util.*;
import java.time.Duration;
import com.crawler.flow.ExpressionEngine;
import com.crawler.flow.context.CrawlerContext;
import com.crawler.flow.executor.ShapeExecutor;
import com.crawler.flow.model.*;
import com.crawler.flow.core.http.GuardedHttp;
import org.springframework.stereotype.Component;
import com.alibaba.fastjson2.JSON;
/** Explicit workflow action. It never sends unless this node executes. */
@Component
public class ChannelNotifyExecutor implements ShapeExecutor {
    private final ExpressionEngine engine;
    public ChannelNotifyExecutor(ExpressionEngine engine){this.engine=engine;}
    public String supportShape(){return "channelNotify";}
    public boolean isThread(){return false;}
    public Shape shape(){return NativeNodeSupport.shape("channelNotify","消息通知");}
    public static Map<String,Object> payload(String channel,String text){
        if(text==null||text.length()>12000)throw new IllegalArgumentException("通知内容最多 12,000 字符");
        return switch(channel){
            case "dingtalk","wecom" -> Map.of("msgtype","text","text",Map.of("content",text));
            case "feishu" -> Map.of("msg_type","text","content",Map.of("text",text));
            case "webhook" -> Map.of("text",text);
            default -> throw new IllegalArgumentException("请选择 dingtalk、wecom、feishu 或 webhook");
        };
    }
    public void execute(CrawlerNode node,CrawlerContext context,Map<String,Object> vars){
        if (context.isTrial()) throw new IllegalArgumentException("安全试跑禁止 消息通知，未执行此节点");
        context.checkRunning();
        String url=Objects.toString(engine.execute(node.getStringJsonValue("notify-url"),vars),"");
        String text=Objects.toString(engine.execute(node.getStringJsonValue("notify-text"),vars),"");
        try{
            var result=GuardedHttp.send("POST",url,Map.of("Content-Type","application/json"),JSON.toJSONString(payload(node.getStringJsonValue("notify-channel"),text)),Duration.ofSeconds(4),Duration.ofSeconds(8));
            if(result.status()<200||result.status()>=300)throw new IllegalStateException("通知返回 HTTP "+result.status());
            vars.put("notificationStatus",result.status());
        }catch(InterruptedException e){Thread.currentThread().interrupt();throw new java.util.concurrent.CancellationException("通知已取消");}
        catch(java.io.IOException e){throw new IllegalStateException("通知请求失败",e);}
    }
}
