package com.crawler.flow.core.service;

import com.crawler.flow.model.CrawlerNode;
import org.junit.jupiter.api.Test;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

class RetrySafetyPolicyTest {
    private CrawlerNode node(Map<String,Object> props) {
        var node=new CrawlerNode();node.setJsonProperty(props);return node;
    }
    @Test void failuresDoNotAuthorizeRetriesOfPotentialSideEffects() {
        for(String shape:new String[]{"executeSql","webhook","channelNotify","export","workbook","attachment","render","unknownPlugin"})
            assertFalse(RetrySafetyPolicy.allows(shape,node(Map.of())));
        assertTrue(RetrySafetyPolicy.allows("request",node(Map.of("method","GET"))));
        assertFalse(RetrySafetyPolicy.allows("jsonApi",node(Map.of("method","POST"))));
        assertTrue(RetrySafetyPolicy.allows("jsonApi",node(Map.of("method","POST","retry-idempotent","1"))));
    }
}
