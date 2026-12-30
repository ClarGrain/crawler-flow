package com.crawler.flow.core.executor.shape;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import java.util.*;
import com.crawler.flow.ExpressionEngine;
import com.crawler.flow.context.CrawlerContext;
import com.crawler.flow.executor.ShapeExecutor;
import com.crawler.flow.model.CrawlerNode;
import com.crawler.flow.model.Shape;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Element;
import org.jsoup.select.Evaluator;
import org.jsoup.select.QueryParser;
import org.springframework.stereotype.Component;

/** Extract each record relative to one container, preserving empty fields and row order. */
@Component
public class RowExtractExecutor implements ShapeExecutor {
    private final ExpressionEngine engine;
    public RowExtractExecutor(ExpressionEngine engine) { this.engine = engine; }
    public String supportShape() { return "rowExtract"; }
    public boolean isThread() { return false; }
    public Shape shape() { return NativeNodeSupport.shape("rowExtract", "容器级提取"); }

    public void execute(CrawlerNode node, CrawlerContext context, Map<String,Object> variables) {
        context.checkRunning();
        String target = NativeNodeSupport.target(node.getStringJsonValue("row-target"), "rows");
        String source = node.getStringJsonValue("row-source");
        String limitValue = node.getStringJsonValue("row-limit");
        int limit;
        try { limit = limitValue == null || limitValue.isBlank() ? 0 : Integer.parseInt(limitValue); }
        catch (NumberFormatException e) { throw new IllegalArgumentException("行数限制必须是非负整数"); }
        Object html = engine.execute(source == null || source.isBlank() ? "${resp.html}" : source, variables);
        variables.put(target, extract(Objects.toString(html, ""), node.getStringJsonValue("row-selector"),
            node.getStringJsonValue("row-fields"), limit, context));
    }

    public static List<Map<String,String>> extract(String html, String rowSelector, String fieldsJson,
                                                   int limit, CrawlerContext context) {
        context.checkRunning();
        if (limit < 0) throw new IllegalArgumentException("行数限制必须是非负整数，0 表示不限");
        if (rowSelector == null || rowSelector.isBlank()) throw new IllegalArgumentException("请填写容器 CSS 选择器");
        Evaluator rows = selector(rowSelector);
        JSONArray fields;
        try { fields = JSON.parseArray(fieldsJson); }
        catch (Exception e) { throw new IllegalArgumentException("row-fields 必须是 JSON 数组字符串", e); }
        if (fields == null || fields.isEmpty()) throw new IllegalArgumentException("至少需要一个提取字段");
        List<Field> definitions = new ArrayList<>();
        Set<String> names = new HashSet<>();
        for (Object value : fields) {
            if (!(value instanceof JSONObject field)) throw new IllegalArgumentException("每个字段必须是 JSON 对象");
            String name = field.getString("name"), css = field.getString("selector"), type = field.getString("type");
            String attr = field.getString("attr");
            if (name == null || name.isBlank() || !names.add(name)) throw new IllegalArgumentException("字段名称不能为空或重复");
            if (css == null || css.isBlank()) throw new IllegalArgumentException("字段需要相对于容器的 CSS 选择器");
            if (!Set.of("text", "attr", "outerhtml").contains(Objects.toString(type, "")))
                throw new IllegalArgumentException("字段类型只支持 text、attr、outerhtml");
            if ("attr".equals(type) && (attr == null || !attr.matches("[\\w:-]+")))
                throw new IllegalArgumentException("属性字段需要有效的 attr 名称");
            definitions.add(new Field(name, ":scope".equals(css) ? null : selector(css.replaceFirst("^:scope(?=\\s|[>+~.#\\[]|$)", ":root")), type, attr));
        }
        List<Map<String,String>> output = new ArrayList<>();
        for (Element container : Jsoup.parse(Objects.toString(html, "")).select(rows)) {
            context.checkRunning();
            Map<String,String> row = new LinkedHashMap<>();
            for (Field field : definitions) {
                context.checkRunning();
                Element match = field.selector == null ? container : container.selectStream(field.selector).filter(element -> element != container).findFirst().orElse(null);
                String value = match == null ? "" : switch (field.type) {
                    case "attr" -> match.attr(field.attr);
                    case "outerhtml" -> match.outerHtml();
                    default -> match.text();
                };
                row.put(field.name, value);
            }
            output.add(row);
            if (limit > 0 && output.size() >= limit) break;
        }
        return output;
    }

    private static Evaluator selector(String css) {
        try { return QueryParser.parse(css); }
        catch (Exception e) { throw new IllegalArgumentException("CSS 选择器格式错误", e); }
    }
    private record Field(String name, Evaluator selector, String type, String attr) {}
}
