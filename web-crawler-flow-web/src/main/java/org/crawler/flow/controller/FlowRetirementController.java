package org.crawler.flow.controller;

import jakarta.servlet.http.HttpServletRequest;
import org.crawler.flow.core.service.FlowRetirementService;
import org.crawler.flow.model.JsonBean;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/crawler/workspace")
public class FlowRetirementController {
    private final FlowRetirementService retirement;
    public FlowRetirementController(FlowRetirementService retirement){this.retirement=retirement;}
    @GetMapping("/purge-preview")
    public JsonBean<?> preview(HttpServletRequest req,@RequestParam String id){
        return new JsonBean<>(retirement.impact(CrawlerFlowController.tenant(req),id));
    }
    @PostMapping("/purge")
    public JsonBean<?> purge(HttpServletRequest req,@RequestParam String id,@RequestParam String name,@RequestParam long deletedAt){
        retirement.purge(CrawlerFlowController.tenant(req),AuthController.current(req),id,name,deletedAt);
        return new JsonBean<>(true);
    }
}
