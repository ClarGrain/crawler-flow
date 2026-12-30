package com.crawler.flow.controller;

import java.util.*;
import jakarta.servlet.http.HttpServletRequest;
import com.crawler.flow.core.service.*;
import com.crawler.flow.model.JsonBean;
import org.quartz.CronExpression;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

/** 人工确认后一次性创建停用流程和用户选中的策略，不执行草稿中的外部动作。 */
@RestController
@RequestMapping("/ai/flows")
public class FlowPlanController {
    private final EditorCollaborationService editor;
    private final CrawlerFlowService flows;
    private final DataQualityAcceptanceService quality;
    private final AlertService alerts;
    private final DataChangeService changes;
    private final WorkspacePolicy policies;
    @Value("${crawler.auth.enabled:true}") private boolean auth;

    public FlowPlanController(EditorCollaborationService editor,CrawlerFlowService flows,
        DataQualityAcceptanceService quality,AlertService alerts,DataChangeService changes,WorkspacePolicy policies){
        this.editor=editor;this.flows=flows;this.quality=quality;
        this.alerts=alerts;this.changes=changes;this.policies=policies;
    }

    public record Plan(String name,String xml,String cron,Integer minimum,String required,Integer failures,
                       String key,String value,Double changePercent){}

    @PostMapping("/create")
    @Transactional
    public JsonBean<?> create(@RequestBody Plan plan,HttpServletRequest req){
        String tenant=CrawlerFlowController.tenant(req), actor=AuthController.current(req);
        Set<String> needed=new HashSet<>(List.of("edit","ai"));
        if(plan.minimum()!=null)needed.add("quality");
        if(plan.failures()!=null || plan.changePercent()!=null)needed.add("rule");
        if(plan.cron()!=null && !plan.cron().isBlank())needed.add("schedule");
        if(auth && !policies.grants(tenant,Objects.toString(req.getSession().getAttribute("GF_ROLE"),"viewer")).containsAll(needed))
            throw new IllegalArgumentException("当前角色无权应用选中的配置，请联系管理员");
        if(plan.name()==null || plan.name().trim().isEmpty() || plan.name().length()>64)
            throw new IllegalArgumentException("请输入 1–64 个字符的流程名称");
        if(plan.cron()!=null && !plan.cron().isBlank() && !CronExpression.isValidExpression(plan.cron().trim()))
            throw new IllegalArgumentException("请检查 Cron 表达式");
        var created=editor.save(tenant,actor,null,plan.name().trim(),plan.xml(),null);
        String id=created.get("id").toString();
        List<String> applied=new ArrayList<>();
        if(plan.cron()!=null && !plan.cron().isBlank()){
            flows.resetCornExpression(id,plan.cron().trim());
            applied.add("定时计划（未启用）");
        }
        if(plan.minimum()!=null){
            quality.save(tenant,id,Map.of("min",plan.minimum(),"required",Objects.toString(plan.required(),""),
                "enabled",true,"action","report"));
            applied.add("自动验收");
        }
        if(plan.failures()!=null){
            var rule=alerts.saveRule(null,plan.name()+" · 连续失败",id,"CONSECUTIVE_FAILURES",
                plan.failures().doubleValue(),60,1,null,"1",30);
            alerts.scopeRule(rule,tenant);
            applied.add("连续失败告警");
        }
        if(plan.changePercent()!=null){
            changes.save(tenant,id,Map.of("key",Objects.toString(plan.key(),""),"value",Objects.toString(plan.value(),""),
                    "enabled",true,"threshold",plan.changePercent()));
            applied.add("数值变化告警");
        }
        policies.change(tenant,actor,"创建采集方案",id,Map.of("应用策略",List.of(List.of(),applied)));
        return new JsonBean<>(Map.of("id",id,"applied",applied));
    }
}
