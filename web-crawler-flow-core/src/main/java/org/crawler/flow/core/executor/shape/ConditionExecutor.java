package org.crawler.flow.core.executor.shape;
import java.util.*;
import org.crawler.flow.ExpressionEngine;
import org.crawler.flow.context.CrawlerContext;
import org.crawler.flow.executor.ShapeExecutor;
import org.crawler.flow.model.*;
import org.springframework.stereotype.Component;
/** Boolean result can be selected directly in the outgoing edge condition. */
@Component
public class ConditionExecutor implements ShapeExecutor {
    private final ExpressionEngine engine;
    public ConditionExecutor(ExpressionEngine engine){this.engine=engine;}
    public String supportShape(){return "condition";}
    public boolean isThread(){return false;}
    public Shape shape(){return NativeNodeSupport.shape("condition","条件判断");}
    public void execute(CrawlerNode node,CrawlerContext context,Map<String,Object> vars){
        context.checkRunning();
        String expr=node.getStringJsonValue("condition-expression");
        if(expr==null||expr.isBlank())throw new IllegalArgumentException("请配置判断表达式");
        Object value=engine.execute(expr,vars);
        if(!(value instanceof Boolean))throw new IllegalArgumentException("判断表达式必须返回布尔值");
        vars.put(NativeNodeSupport.target(node.getStringJsonValue("condition-target"),"conditionResult"),value);
    }
}
