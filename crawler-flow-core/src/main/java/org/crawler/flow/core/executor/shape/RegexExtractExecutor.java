package org.crawler.flow.core.executor.shape;
import java.util.*;
import java.util.regex.*;
import org.crawler.flow.*;
import org.crawler.flow.context.CrawlerContext;
import org.crawler.flow.executor.ShapeExecutor;
import org.crawler.flow.model.*;
import org.springframework.stereotype.Component;

/** A deliberately restricted regular-expression subset without backtracking repetitions. */
@Component
public class RegexExtractExecutor implements ShapeExecutor {
    private final ExpressionEngine engine;
    public RegexExtractExecutor(ExpressionEngine engine){this.engine=engine;}
    public String supportShape(){return "regexExtract";}
    public boolean isThread(){return false;}
    public Shape shape(){return NativeNodeSupport.shape("regexExtract","正则提取");}
    public static List<String> extract(String source,String regex,int group){
        if(source==null||source.length()>100000)throw new IllegalArgumentException("正则输入最多 100,000 字符");
        if(regex==null||regex.length()>256||group<0||group>10)throw new IllegalArgumentException("正则或分组配置无效");
        // Only literals, classes, anchors and fixed repetitions are accepted. + * | lookarounds/backreferences are excluded.
        if(regex.matches("(?s).*[+*|?].*")||regex.contains("(?")||regex.matches("(?s).*\\\\[1-9].*")||
                regex.matches("(?s).*\\{[^}]*,[^}]*}.*"))
            throw new IllegalArgumentException("仅支持字面量、字符类、捕获分组及固定次数 {n}，不支持回溯量词");
        if(regex.contains("){")||regex.contains("}{"))throw new IllegalArgumentException("不支持嵌套重复");
        Matcher counts=Pattern.compile("\\{([0-9]+)}").matcher(regex);
        while(counts.find())if(Long.parseLong(counts.group(1))>1000)throw new IllegalArgumentException("固定重复最多 1000 次");
        Pattern pattern=Pattern.compile(regex);
        Matcher match=pattern.matcher(source);
        if(group>match.groupCount())throw new IllegalArgumentException("捕获分组不存在");
        List<String> rows=new ArrayList<>();
        while(match.find()){
            if(rows.size()==1000)throw new IllegalArgumentException("匹配超过 1,000 项");
            rows.add(match.group(group));
        }
        return rows;
    }
    public void execute(CrawlerNode node,CrawlerContext context,Map<String,Object> vars){
        context.checkRunning();
        Object input=engine.execute(node.getStringJsonValue("regex-source"),vars);
        int group;
        try{group=Integer.parseInt(node.getStringJsonValue("regex-group")==null||node.getStringJsonValue("regex-group").isBlank()?"0":node.getStringJsonValue("regex-group"));}catch(Exception e){throw new IllegalArgumentException("分组必须是整数");}
        vars.put(NativeNodeSupport.target(node.getStringJsonValue("regex-target"),"matches"),extract(Objects.toString(input,""),node.getStringJsonValue("regex-pattern"),group));
    }
}
