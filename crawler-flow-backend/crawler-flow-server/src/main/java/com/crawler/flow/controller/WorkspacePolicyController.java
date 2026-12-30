package com.crawler.flow.controller;

import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Map;
import com.crawler.flow.core.service.WorkspacePolicy;
import com.crawler.flow.model.JsonBean;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/auth")
public class WorkspacePolicyController {
    private final WorkspacePolicy policy;
    public WorkspacePolicyController(WorkspacePolicy policy){this.policy=policy;}

    @GetMapping("/users/permissions")
    public JsonBean<?> matrix(HttpServletRequest req){
        return new JsonBean<>(policy.matrix(CrawlerFlowController.tenant(req)));
    }
    @PostMapping("/users/permissions")
    public JsonBean<?> save(HttpServletRequest req,@RequestBody Map<String,List<String>> roles) {
        policy.update(CrawlerFlowController.tenant(req),AuthController.current(req),roles);
        return matrix(req);
    }
    @GetMapping("/audit/changes")
    public JsonBean<?> changes(HttpServletRequest req,@RequestParam(defaultValue="")String keyword,
                                @RequestParam(defaultValue="1")int page){
        return new JsonBean<>(policy.history(CrawlerFlowController.tenant(req),keyword,page));
    }
}
