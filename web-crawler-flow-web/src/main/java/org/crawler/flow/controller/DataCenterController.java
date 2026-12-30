package org.crawler.flow.controller;

import java.util.*;
import jakarta.servlet.http.HttpServletRequest;
import org.crawler.flow.core.service.DataCenterService;
import org.crawler.flow.model.JsonBean;
import org.crawler.flow.security.AuthInterceptor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/crawler/data-center")
public class DataCenterController {
    private final DataCenterService service;
    @org.springframework.beans.factory.annotation.Autowired private org.crawler.flow.core.service.DataComparisonService comparisons;
    @org.springframework.beans.factory.annotation.Autowired private org.crawler.flow.core.service.DataAnalysisService analysis;
    @org.springframework.beans.factory.annotation.Autowired private org.crawler.flow.core.service.DataLifecycleService lifecycle;
    @org.springframework.beans.factory.annotation.Autowired private org.crawler.flow.core.service.DataChangeService changes;
    @org.springframework.beans.factory.annotation.Autowired private org.crawler.flow.core.service.DataImageService images;
    @org.springframework.beans.factory.annotation.Autowired private org.crawler.flow.core.service.DataQualityAcceptanceService quality;
    @Value("${crawler.auth.enabled:true}") private boolean authEnabled;
    public DataCenterController(DataCenterService service){this.service=service;}
    @GetMapping("/quality-rule") public JsonBean<?> qualityRule(String flowId,HttpServletRequest req){return new JsonBean<>(quality.rule(CrawlerFlowController.tenant(req),flowId));}
    @PostMapping("/quality-rule") public JsonBean<?> qualitySave(@RequestBody Map<String,Object> body,HttpServletRequest req){
        if(authEnabled&&(req.getSession(false)==null||!List.of("admin","editor").contains(String.valueOf(req.getSession(false).getAttribute(AuthInterceptor.SESSION_ROLE)))))throw new ResponseStatusException(HttpStatus.FORBIDDEN,"保存质量规则需要编辑权限");
        return new JsonBean<>(quality.save(CrawlerFlowController.tenant(req),String.valueOf(body.get("flowId")),body));
    }
    @GetMapping("/quality-checks") public JsonBean<?> qualityChecks(String flowId,HttpServletRequest req){return new JsonBean<>(quality.checks(CrawlerFlowController.tenant(req),flowId));}
    @GetMapping("/datasets") public JsonBean<?> datasets(HttpServletRequest req){return new JsonBean<>(service.datasets(CrawlerFlowController.tenant(req)));}
    @GetMapping("/executions") public JsonBean<?> executions(String flowId,HttpServletRequest req){return new JsonBean<>(service.executions(CrawlerFlowController.tenant(req),flowId));}
    @GetMapping("/rows") public JsonBean<?> rows(String flowId,String executionId,String q,String sort,@RequestParam(defaultValue="false") boolean desc,@RequestParam(defaultValue="1") int page,@RequestParam(defaultValue="50") int limit,HttpServletRequest req){return new JsonBean<>(service.rows(CrawlerFlowController.tenant(req),flowId,executionId,q,sort,desc,page,limit));}
    @GetMapping("/export.xlsx") public org.springframework.http.ResponseEntity<byte[]> excel(String flowId,String executionId,String q,String sort,@RequestParam(defaultValue="false") boolean desc,@RequestParam(required=false) String columns,HttpServletRequest req){
        String tenant=CrawlerFlowController.tenant(req);
        List<String> requested=columns==null?null:com.alibaba.fastjson2.JSON.parseArray(columns,String.class);
        if(columns!=null&&requested==null)throw new IllegalArgumentException("请选择有效的导出字段");
        List<String> selected=service.exportColumns(tenant,flowId,executionId,requested);
        var rows=service.completeRows(tenant,flowId,executionId,q,sort,desc);
        byte[] body=org.crawler.flow.core.service.DataCenterWorkbook.write(selected,rows);
        return org.springframework.http.ResponseEntity.ok().header("Content-Disposition","attachment; filename=\"dataset.xlsx\"").contentType(org.springframework.http.MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")).body(body);
    }
    @GetMapping("/compare") public JsonBean<?> compare(String flowId,String before,String after,String key,HttpServletRequest req){return new JsonBean<>(comparisons.create(CrawlerFlowController.tenant(req),flowId,before,after,key));}
    @GetMapping("/cleanup-preview") public JsonBean<?> preview(String flowId,String before,HttpServletRequest req){admin(req);return new JsonBean<>(service.cleanupPreview(CrawlerFlowController.tenant(req),flowId,before));}
    @PostMapping("/cleanup") public JsonBean<?> cleanup(@RequestBody Map<String,Object> body,HttpServletRequest req){admin(req);Object expected=body.get("expected");if(!(expected instanceof Number))throw new IllegalArgumentException("清理数量无效");return new JsonBean<>(service.cleanup(CrawlerFlowController.tenant(req),String.valueOf(body.get("token")),((Number)expected).longValue()));}
    @GetMapping("/compare-page") public JsonBean<?> comparisonPage(String id,@RequestParam(defaultValue="1")int page,@RequestParam(defaultValue="200")int limit,HttpServletRequest req){return new JsonBean<>(comparisons.page(CrawlerFlowController.tenant(req),id,page,limit));}
    @GetMapping("/analysis")
    public JsonBean<?> analysis(String flowId,String executionId,String q,String question,String field,
            @RequestParam(required=false) String key,HttpServletRequest req){
        return new JsonBean<>(analysis.analyze(CrawlerFlowController.tenant(req),flowId,executionId,q,question,field,key));
    }
    /** Compatibility for internal callers that do not select a comparison key. */
    public JsonBean<?> analysis(String flowId,String executionId,String q,String question,String field,HttpServletRequest req){
        return analysis(flowId,executionId,q,question,field,null,req);
    }
    @PostMapping("/validate") public JsonBean<?> validate(@RequestBody Map<String,Object> body,HttpServletRequest req){
        String tenant=CrawlerFlowController.tenant(req),flow=String.valueOf(body.get("flowId"));
        var rows=service.completeRows(tenant,flow,Objects.toString(body.get("executionId"),null),Objects.toString(body.get("q"),""));
        var rules=org.crawler.flow.core.service.DataQualityAcceptanceService.normalize(body);
        return new JsonBean<>(org.crawler.flow.core.service.DataQualityAcceptanceService.assess(rows,rules,rows.size(),null));
    }
    @GetMapping("/policies") public JsonBean<?> policy(String flowId,HttpServletRequest req){return new JsonBean<>(lifecycle.policy(CrawlerFlowController.tenant(req),flowId));}
    @PostMapping("/policies") public JsonBean<?> policySave(@RequestBody Map<String,Object> body,HttpServletRequest req){admin(req);return new JsonBean<>(lifecycle.save(CrawlerFlowController.tenant(req),String.valueOf(body.get("flowId")),body));}
    @PostMapping("/archive") public JsonBean<?> archive(@RequestBody Map<String,Object> body,HttpServletRequest req){admin(req);int days;try{days=Integer.parseInt(Objects.toString(body.get("retentionDays"),"90"));}catch(Exception e){throw new IllegalArgumentException("保留天数无效");}return new JsonBean<>(lifecycle.archiveNow(CrawlerFlowController.tenant(req),String.valueOf(body.get("flowId")),days));}
    @GetMapping("/archives") public JsonBean<?> archives(String flowId,HttpServletRequest req){return new JsonBean<>(lifecycle.archives(CrawlerFlowController.tenant(req),flowId));}
    @GetMapping("/archives/{id}/download") public org.springframework.http.ResponseEntity<byte[]> archiveDownload(@PathVariable String id,HttpServletRequest req){return org.springframework.http.ResponseEntity.ok().header("Content-Disposition","attachment; filename=\"archive-"+id+".jsonl.gz\"").contentType(org.springframework.http.MediaType.parseMediaType("application/gzip")).body(lifecycle.download(CrawlerFlowController.tenant(req),id));}
    @GetMapping("/change-rule") public JsonBean<?> changeRule(String flowId,HttpServletRequest req){return new JsonBean<>(changes.rule(CrawlerFlowController.tenant(req),flowId));}
    @PostMapping("/change-rule") public JsonBean<?> saveChangeRule(@RequestBody Map<String,Object> body,HttpServletRequest req){edit(req);return new JsonBean<>(changes.save(CrawlerFlowController.tenant(req),String.valueOf(body.get("flowId")),body));}
    @GetMapping("/changes") public JsonBean<?> changes(String flowId,HttpServletRequest req){return new JsonBean<>(changes.events(CrawlerFlowController.tenant(req),flowId));}
    @GetMapping("/quarantines") public JsonBean<?> quarantines(String flowId,HttpServletRequest req){return new JsonBean<>(quality.quarantines(CrawlerFlowController.tenant(req),flowId));}
    @GetMapping("/quarantines/{id}/download") public org.springframework.http.ResponseEntity<byte[]> quarantine(@PathVariable String id,HttpServletRequest req){return org.springframework.http.ResponseEntity.ok().header("Content-Disposition","attachment; filename=\"quarantine-"+id+".json\"").contentType(org.springframework.http.MediaType.APPLICATION_JSON).body(quality.quarantineRows(CrawlerFlowController.tenant(req),id).getBytes(java.nio.charset.StandardCharsets.UTF_8));}
    @GetMapping("/image") public org.springframework.http.ResponseEntity<byte[]> image(String flowId,String url,HttpServletRequest req){service.guard(CrawlerFlowController.tenant(req),flowId);return org.springframework.http.ResponseEntity.ok().header("Cache-Control","no-store").header("Content-Security-Policy","default-src 'none'; sandbox").header("X-Content-Type-Options","nosniff").contentType(org.springframework.http.MediaType.IMAGE_PNG).body(images.load(url));}
    private void edit(HttpServletRequest req){if(authEnabled&&(req.getSession(false)==null||!List.of("admin","editor").contains(String.valueOf(req.getSession(false).getAttribute(AuthInterceptor.SESSION_ROLE)))))throw new ResponseStatusException(HttpStatus.FORBIDDEN,"需要编辑权限");}
    @ExceptionHandler(ResponseStatusException.class)
    public org.springframework.http.ResponseEntity<JsonBean<?>> denied(ResponseStatusException e){return org.springframework.http.ResponseEntity.status(e.getStatusCode()).body(new JsonBean<>(0,e.getReason()));}
    private void admin(HttpServletRequest req){if(authEnabled&&(req.getSession(false)==null||!"admin".equals(req.getSession(false).getAttribute(AuthInterceptor.SESSION_ROLE))))throw new ResponseStatusException(HttpStatus.FORBIDDEN,"清理数据需要管理员权限");}
}
