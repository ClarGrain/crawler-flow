package org.crawler.flow.controller;

import jakarta.servlet.http.HttpServletRequest;
import org.crawler.flow.core.service.ExecutionQueueService;
import org.crawler.flow.core.service.CrawlerFlowService;
import org.crawler.flow.model.JsonBean;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Current-tenant queue order changes. Permission enforcement also runs in AuthInterceptor. */
@RestController
public class QueuePriorityController {
    private final ExecutionQueueService queue;
    private final CrawlerFlowService flows;
    public QueuePriorityController(ExecutionQueueService queue,CrawlerFlowService flows) {
        this.queue=queue;
        this.flows=flows;
    }
    @PostMapping("/crawler/workspace/prioritize")
    public JsonBean<Boolean> prioritize(@RequestParam String id,HttpServletRequest request) {
        String tenant=CrawlerFlowController.tenant(request);
        boolean moved=queue.prioritize(id,flowId->{
            try { flows.assertTenant(flowId,tenant);return true; }
            catch (IllegalArgumentException denied) { return false; }
        });
        return new JsonBean<>(moved?1:0,moved?"排队任务已置顶":"任务已开始或不在等待队列中",moved);
    }
}
