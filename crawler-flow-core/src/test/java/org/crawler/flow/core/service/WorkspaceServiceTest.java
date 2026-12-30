package org.crawler.flow.core.service;

import static org.junit.jupiter.api.Assertions.*;
import java.util.Date;
import org.crawler.flow.core.repository.CrawlerFlowRepository;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.annotation.Transactional;

class WorkspaceServiceTest {
    @Test void tagsKeepOrderAndRejectOversizeValues() {
        assertEquals("图书,价格",WorkspaceService.normalizeTags(" 图书，价格, 图书,,"));
        assertEquals("",WorkspaceService.normalizeTags(" , "));
        assertThrows(IllegalArgumentException.class,()->WorkspaceService.normalizeTags("a,b,c,d,e,f,g,h,i"));
        assertThrows(IllegalArgumentException.class,()->WorkspaceService.normalizeTags("a".repeat(25)));
    }
    @Test void backgroundCountersHaveTheirOwnTransactionBoundary() throws Exception {
        // Pool threads finish the task outside the HTTP request and Quartz transactions.
        assertNotNull(CrawlerFlowRepository.class.getMethod("executeCountIncrement",String.class,Date.class)
            .getAnnotation(Transactional.class));
        assertNotNull(CrawlerFlowRepository.class.getMethod("executeCountIncrementAndExecuteTime",String.class,Date.class,Date.class)
            .getAnnotation(Transactional.class));
    }
}
