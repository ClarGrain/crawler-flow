package com.crawler.flow.core.executor.shape;

import java.math.BigDecimal;
import java.util.*;
import com.alibaba.fastjson2.JSON;
import com.crawler.flow.ExpressionEngine;
import com.crawler.flow.context.CrawlerContext;
import com.crawler.flow.executor.ShapeExecutor;
import com.crawler.flow.model.CrawlerNode;
import com.crawler.flow.model.Shape;
import org.springframework.stereotype.Component;

/** Bounded local field projection. Mapping values are literal source field names, never code. */
@Component
public class FieldMapExecutor implements ShapeExecutor {
    private final ExpressionEngine engine;
    public FieldMapExecutor(ExpressionEngine engine){this.engine=engine;}
    public String supportShape(){return "fieldMap";}
    public boolean isThread(){return false;}
    public Shape shape(){return NativeNodeSupport.shape("fieldMap","字段映射");}
    public void execute(CrawlerNode node,CrawlerContext context,Map<String,Object> variables){
        context.checkRunning();
        String mapping=node.getStringJsonValue("map-fields");
        if(mapping==null||mapping.length()>20000)throw new IllegalArgumentException("请配置不超过 20,000 字符的 JSON 字段映射");
        Map<String,Object> fields;
        try{fields=JSON.parseObject(mapping);}catch(Exception e){throw new IllegalArgumentException("字段映射必须是 JSON 对象");}
        if(fields==null||fields.isEmpty()||fields.size()>100)throw new IllegalArgumentException("字段映射需要 1–100 个字段");
        String expression=node.getStringJsonValue("map-source");
        if(expression==null||expression.isBlank())throw new IllegalArgumentException("请填写字段映射源表达式");
        Object value=engine.execute(expression,variables);
        Object result;
        if(value instanceof Map<?,?> row)result=mapRow(row,fields);
        else if(value instanceof Collection<?> rows){
            if(rows.size()>10000)throw new IllegalArgumentException("字段映射最多处理 10,000 行");
            List<Object> output=new ArrayList<>();
            for(Object item:rows){context.checkRunning();if(!(item instanceof Map<?,?> row))throw new IllegalArgumentException("字段映射列表中的每项必须是对象");output.add(mapRow(row,fields));}
            result=output;
        }else throw new IllegalArgumentException("字段映射源数据必须是对象或对象列表");
        variables.put(NativeNodeSupport.target(node.getStringJsonValue("map-target"),"mappedRows"),result);
    }
    public static Map<String,Object> mapRow(Map<?,?> row,Map<String,Object> fields){
        Map<String,Object> out=new LinkedHashMap<>();
        for(var entry:fields.entrySet()){
            if(entry.getKey().isBlank()||entry.getKey().length()>128)throw new IllegalArgumentException("目标字段名不能为空或超过 128 字符");
            Object config=entry.getValue(),value;String from,type="keep";
            if(config instanceof String field){from=field;value=row.get(from);}
            else if(config instanceof Map<?,?> options){if(!(options.get("from") instanceof String field)||field.isBlank())throw new IllegalArgumentException("映射配置需要填写 from 源字段名");from=field;type=options.get("type")==null?"keep":String.valueOf(options.get("type"));value=row.containsKey(from)?row.get(from):options.get("default");}
            else throw new IllegalArgumentException("字段映射值必须是源字段名，或包含 from/type/default 的对象");
            if(!Set.of("keep","string","number","boolean").contains(type))throw new IllegalArgumentException("不支持的字段类型："+type);
            if(value!=null){
                switch(type){
                    case "keep":break;
                    case "string":value=String.valueOf(value);break;
                    case "number":try{value=new BigDecimal(String.valueOf(value).trim());}catch(Exception e){throw new IllegalArgumentException("字段“"+from+"”无法转换为数字");}break;
                    case "boolean":String bool=String.valueOf(value).trim();if(!Set.of("true","false","1","0").contains(bool))throw new IllegalArgumentException("布尔字段只接受 true/false/1/0");value=bool.equals("true")||bool.equals("1");break;
                    default:throw new IllegalArgumentException("不支持的字段类型："+type);
                }
            }
            out.put(entry.getKey(),value);
        }
        return out;
    }
}
