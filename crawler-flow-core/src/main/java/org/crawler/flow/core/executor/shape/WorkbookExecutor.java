package org.crawler.flow.core.executor.shape;
import java.util.*;
import java.nio.file.*;
import org.crawler.flow.ExpressionEngine;
import org.crawler.flow.context.CrawlerContext;
import org.crawler.flow.executor.ShapeExecutor;
import org.crawler.flow.model.*;
import org.crawler.flow.core.service.DataCenterWorkbook;
import org.springframework.stereotype.Component;
/** Generated artifact names only. No user-supplied local path. */
@Component
public class WorkbookExecutor implements ShapeExecutor {
    private final ExpressionEngine engine;
    public WorkbookExecutor(ExpressionEngine engine){this.engine=engine;}
    public String supportShape(){return "workbook";}
    public boolean isThread(){return false;}
    public Shape shape(){return NativeNodeSupport.shape("workbook","Excel 输出");}
    @SuppressWarnings("unchecked")
    public void execute(CrawlerNode node,CrawlerContext context,Map<String,Object> vars){
        if (context.isTrial()) throw new IllegalArgumentException("安全试跑禁止 Excel 文件导出，未执行此节点");
        context.checkRunning();
        Object source=engine.execute(node.getStringJsonValue("workbook-source"),vars);
        if(!(source instanceof List<?> rows)||rows.size()>5000)throw new IllegalArgumentException("Excel 数据必须是最多 5,000 行的对象列表");
        List<Map<String,Object>> data=new ArrayList<>();Set<String> fields=new LinkedHashSet<>();
        for(Object r:rows){if(!(r instanceof Map<?,?>))throw new IllegalArgumentException("Excel 每行必须为对象");Map<String,Object> row=(Map<String,Object>)r;data.add(row);fields.addAll(row.keySet());}
        try{
            Path root=Path.of("artifacts","excel").toAbsolutePath().normalize();Files.createDirectories(root);
            Path file=root.resolve(UUID.randomUUID()+".xlsx");
            Files.write(file,DataCenterWorkbook.write(new ArrayList<>(fields),data),StandardOpenOption.CREATE_NEW);
            vars.put(NativeNodeSupport.target(node.getStringJsonValue("workbook-target"),"workbookResult"),file.toString());
        }catch(java.io.IOException e){throw new IllegalStateException("无法保存 Excel 产物",e);}
    }
}
