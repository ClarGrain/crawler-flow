package org.crawler.flow.controller;

import jakarta.servlet.http.HttpServletRequest;
import java.util.*;
import org.crawler.flow.core.service.AlertRoutingService;
import org.crawler.flow.model.JsonBean;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/alerts")
public class AlertRoutingController {
    private final AlertRoutingService service;
    public AlertRoutingController(AlertRoutingService service){this.service=service;}

    @GetMapping("/routing")
    public JsonBean<?> routes(HttpServletRequest request){
        String tenant=CrawlerFlowController.tenant(request);
        return new JsonBean<>(Map.of("members",service.members(tenant),"routes",service.routing(tenant)));
    }
    @PostMapping("/routing")
    public JsonBean<?> configure(@RequestParam String flowId,@RequestParam(defaultValue="")String assignee,
            @RequestParam int grace,HttpServletRequest request){
        service.configure(CrawlerFlowController.tenant(request),flowId,AuthController.current(request),assignee,grace);
        return new JsonBean<>(true);
    }
    @GetMapping("/records/owners")
    public JsonBean<?> owners(@RequestParam List<String> ids,HttpServletRequest request){
        return new JsonBean<>(service.owners(CrawlerFlowController.tenant(request),ids));
    }
    @PostMapping("/records/assign")
    public JsonBean<?> assign(@RequestParam String id,@RequestParam String assignee,HttpServletRequest request){
        service.assign(CrawlerFlowController.tenant(request),AuthController.current(request),id,assignee);
        return new JsonBean<>(true);
    }
}
