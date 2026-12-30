package org.crawler.flow.controller;

import java.util.*;
import jakarta.servlet.http.HttpServletRequest;
import org.crawler.flow.core.service.EditorCollaborationService;
import org.crawler.flow.model.JsonBean;
import org.springframework.web.bind.annotation.*;

@RestController @RequestMapping("/crawler/editor")
public class EditorCollaborationController {
    @org.springframework.beans.factory.annotation.Value("${crawler.auth.enabled:true}") private boolean authEnabled;
    private void writable(HttpServletRequest req){
        if(authEnabled&&(req.getSession(false)==null||!List.of("admin","editor").contains(Objects.toString(req.getSession(false).getAttribute("GF_ROLE"),""))))
            throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.FORBIDDEN,"需要编辑权限");
    }
    private final EditorCollaborationService service;
    public EditorCollaborationController(EditorCollaborationService service){this.service=service;}
    private String tenant(HttpServletRequest r){return CrawlerFlowController.tenant(r);}
    private String user(HttpServletRequest r){return CrawlerFlowController.currentUser(r);}
    private String str(Map<String,Object>b,String key){return Objects.toString(b.get(key),"");}
    @GetMapping("/revision") public JsonBean<?> revision(String id,HttpServletRequest r){return new JsonBean<>(service.current(tenant(r),id));}
    @GetMapping("/draft") public JsonBean<?> draft(@RequestParam String key,HttpServletRequest r){return new JsonBean<>(service.draft(tenant(r),user(r),key));}
    @PostMapping("/draft") public JsonBean<?> draft(@RequestBody Map<String,Object>b,HttpServletRequest r){writable(r);service.saveDraft(tenant(r),user(r),str(b,"key"),str(b,"xml"),str(b,"revision"),str(b,"draftRevision"),str(b,"baseXml"));return new JsonBean<>(true);}
    @PostMapping("/discard") public JsonBean<?> discard(@RequestBody Map<String,Object>b,HttpServletRequest r){writable(r);service.deleteDraft(tenant(r),user(r),str(b,"key"));return new JsonBean<>(true);}
    @PostMapping("/save")
    public JsonBean<?> save(@RequestBody Map<String,Object> body,HttpServletRequest req){
        writable(req);
        String id=str(body,"id");
        var result=service.save(tenant(req),user(req),id.isBlank()?null:id,str(body,"name"),str(body,"xml"),str(body,"revision"));
        if(result.get("id") instanceof String saved)req.setAttribute("gf-audit-target",saved);
        return new JsonBean<>(result);
    }
}
