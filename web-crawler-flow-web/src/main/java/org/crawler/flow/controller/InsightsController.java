package org.crawler.flow.controller;

import jakarta.servlet.http.HttpServletRequest;
import org.crawler.flow.core.service.WorkspaceInsights;
import org.crawler.flow.model.JsonBean;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/crawler/workspace")
public class InsightsController {
    private final WorkspaceInsights insights;
    public InsightsController(WorkspaceInsights insights){this.insights=insights;}

    @GetMapping("/monitor/series")
    public JsonBean<?> series(@RequestParam(defaultValue="24") int hours){
        return new JsonBean<>(insights.series(hours));
    }

    @GetMapping("/insights")
    public JsonBean<?> scores(HttpServletRequest req,@RequestParam(defaultValue="7") int days,
            @RequestParam(required=false)String flowId){
        return new JsonBean<>(insights.insights(CrawlerFlowController.tenant(req),days,flowId));
    }
}
