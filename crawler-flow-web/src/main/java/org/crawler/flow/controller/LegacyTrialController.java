package org.crawler.flow.controller;

import jakarta.servlet.http.HttpServletRequest;
import org.crawler.flow.core.service.TrialResultService;
import org.crawler.flow.model.JsonBean;
import org.crawler.flow.security.AuthInterceptor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.*;
import java.util.Map;

@RestController
@RequestMapping("/crawler/trials/legacy")
public class LegacyTrialController {
    private final TrialResultService trials;
    @Value("${crawler.auth.enabled:true}") private boolean authEnabled=true;
    public LegacyTrialController(TrialResultService trials){this.trials=trials;}

    @GetMapping("/{id}")
    public JsonBean<?> preview(@PathVariable String id,@RequestParam(defaultValue="1") int page,HttpServletRequest request){
        return new JsonBean<>(trials.legacyPreview(id,CrawlerFlowController.tenant(request),page));
    }

    @PostMapping("/{id}/restore")
    public JsonBean<?> restore(@PathVariable String id,@RequestBody Map<String,Object> body,HttpServletRequest request){
        if(authEnabled&&(request.getSession(false)==null||!"admin".equals(request.getSession(false).getAttribute(AuthInterceptor.SESSION_ROLE))))
            throw new IllegalArgumentException("存量试跑恢复需要当前租户管理员");
        if(!Boolean.TRUE.equals(body.get("confirm"))||!(body.get("expectedRows") instanceof Number expected))
            throw new IllegalArgumentException("请先核查原始明细及行数，并确认恢复");
        long count;
        try{count=new java.math.BigDecimal(expected.toString()).longValueExact();}
        catch(ArithmeticException|NumberFormatException invalid){throw new IllegalArgumentException("确认行数必须为整数");}
        return new JsonBean<>(trials.restoreLegacy(id,CrawlerFlowController.tenant(request),count));
    }
}
