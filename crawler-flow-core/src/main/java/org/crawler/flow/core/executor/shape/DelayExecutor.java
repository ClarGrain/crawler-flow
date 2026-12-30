package org.crawler.flow.core.executor.shape;

import java.util.Map;
import java.util.concurrent.CancellationException;
import org.crawler.flow.context.CrawlerContext;
import org.crawler.flow.executor.ShapeExecutor;
import org.crawler.flow.model.CrawlerNode;
import org.crawler.flow.model.Shape;
import org.springframework.stereotype.Component;

/** Fixed bounded wait with cooperative cancellation. */
@Component
public class DelayExecutor implements ShapeExecutor {
    public String supportShape(){return "delay";}
    public boolean isThread(){return false;}
    public Shape shape(){return NativeNodeSupport.shape("delay","延迟等待");}
    public void execute(CrawlerNode node,CrawlerContext context,Map<String,Object> variables){
        long millis;
        try{millis=Long.parseLong(node.getStringJsonValue("delay-ms"));}catch(Exception e){throw new IllegalArgumentException("等待时间必须为 0–60,000 毫秒的整数");}
        if(millis<0||millis>60000)throw new IllegalArgumentException("等待时间必须为 0–60,000 毫秒的整数");
        long until=System.nanoTime()+millis*1000000L;
        context.checkRunning();
        while(System.nanoTime()<until){
            context.awaitIfPaused();context.checkRunning();
            try{Thread.sleep(Math.min(100,Math.max(1,(until-System.nanoTime())/1000000)));}
            catch(InterruptedException e){Thread.currentThread().interrupt();throw new CancellationException("等待被中断");}
        }
        context.checkRunning();
    }
}
