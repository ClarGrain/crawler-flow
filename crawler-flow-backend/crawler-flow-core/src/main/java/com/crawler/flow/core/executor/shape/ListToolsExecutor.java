package com.crawler.flow.core.executor.shape;

import java.util.*;
import com.crawler.flow.ExpressionEngine;
import com.crawler.flow.context.CrawlerContext;
import com.crawler.flow.executor.ShapeExecutor;
import com.crawler.flow.model.CrawlerNode;
import com.crawler.flow.model.Shape;
import org.springframework.stereotype.Component;

/** Literal split, join and one-level flatten. No regular expressions or arbitrary code. */
@Component
public class ListToolsExecutor implements ShapeExecutor {
    private final ExpressionEngine engine;
    public ListToolsExecutor(ExpressionEngine engine){this.engine=engine;}
    public String supportShape(){return "listTools";}
    public boolean isThread(){return false;}
    public Shape shape(){return NativeNodeSupport.shape("listTools","列表合并拆分");}
    public void execute(CrawlerNode node,CrawlerContext context,Map<String,Object> variables){
        context.checkRunning();
        String expression=node.getStringJsonValue("list-source");
        if(expression==null||expression.isBlank())throw new IllegalArgumentException("请填写列表源表达式");
        String delimiter=node.getStringJsonValue("list-delimiter");if(delimiter==null)delimiter=",";
        variables.put(NativeNodeSupport.target(node.getStringJsonValue("list-target"),"listResult"),convert(engine.execute(expression,variables),node.getStringJsonValue("list-operation"),delimiter));
    }
    public static Object convert(Object source,String operation,String delimiter){
        if(delimiter==null||delimiter.isEmpty()||delimiter.length()>64)throw new IllegalArgumentException("分隔符长度需要在 1–64 字符之间");
        if("split".equals(operation)){
            if(!(source instanceof String text)||text.length()>1000000)throw new IllegalArgumentException("拆分源数据必须是最多 1,000,000 字符的文本");
            List<String> out=new ArrayList<>();int start=0,index;
            while((index=text.indexOf(delimiter,start))>=0){if(out.size()>=9999)throw new IllegalArgumentException("拆分结果超过 10,000 项");out.add(text.substring(start,index));start=index+delimiter.length();}
            out.add(text.substring(start));return out;
        }
        if(!(source instanceof Collection<?> rows)||rows.size()>10000)throw new IllegalArgumentException("合并源数据必须是最多 10,000 项的列表");
        if("join".equals(operation)){
            StringBuilder out=new StringBuilder();boolean first=true;for(Object item:rows){if(!first)out.append(delimiter);first=false;out.append(item==null?"":String.valueOf(item));if(out.length()>1000000)throw new IllegalArgumentException("合并文本超过 1,000,000 字符");}return out.toString();
        }
        if("flatten".equals(operation)){
            List<Object> out=new ArrayList<>();for(Object item:rows){if(!(item instanceof Collection<?> nested))throw new IllegalArgumentException("展开源数据必须是列表的列表");if(out.size()+nested.size()>10000)throw new IllegalArgumentException("合并结果超过 10,000 项");out.addAll(nested);}return out;
        }
        throw new IllegalArgumentException("请选择 split、join 或 flatten 操作");
    }
}
