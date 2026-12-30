package com.crawler.flow.core.executor.shape;
import java.util.*;
import com.crawler.flow.context.CrawlerContext;
import com.crawler.flow.executor.ShapeExecutor;
import com.crawler.flow.model.*;
import org.springframework.stereotype.Component;
/** Materializes explicit page numbers or a literal list, used by a downstream node's loop. */
@Component
public class PaginationExecutor implements ShapeExecutor {
    public String supportShape(){return "pagination";}
    public boolean isThread(){return false;}
    public Shape shape(){return NativeNodeSupport.shape("pagination","分页与遍历");}
    public static List<Integer> pages(int from,int to,int step){
        if(step<=0||from<0||to<from||((long)to-from)/step>=10000)throw new IllegalArgumentException("页码范围应递增且最多 10,000 页");
        List<Integer> result=new ArrayList<>();
        for(long n=from;n<=to;n+=step)result.add((int)n);
        return result;
    }
    public void execute(CrawlerNode node,CrawlerContext context,Map<String,Object> vars){
        context.checkRunning();
        try{vars.put(NativeNodeSupport.target(node.getStringJsonValue("pages-target"),"pages"),pages(Integer.parseInt(node.getStringJsonValue("pages-from")),Integer.parseInt(node.getStringJsonValue("pages-to")),Integer.parseInt(node.getStringJsonValue("pages-step")==null||node.getStringJsonValue("pages-step").isBlank()?"1":node.getStringJsonValue("pages-step"))));}
        catch(NumberFormatException e){throw new IllegalArgumentException("页码和步长必须是整数");}
    }
}
