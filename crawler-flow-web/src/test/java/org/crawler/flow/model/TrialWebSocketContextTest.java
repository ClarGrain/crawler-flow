package org.crawler.flow.model;

import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class TrialWebSocketContextTest {
    @Test void previewEventsRespectTheSameCapAsStoredTrialRows() {
        AtomicInteger events = new AtomicInteger();
        var context = new CrawlerWebSocketContext(null) {
            @Override public <T> void write(WebSocketEvent<T> event) { events.incrementAndGet(); }
        };
        context.setTrial(true);
        context.setRunLimit(3);
        for (int i = 0; i < 20; i++) context.addOutput(new CrawlerOutput());
        assertEquals(3,context.getOutputs().size());
        assertEquals(3,events.get());
    }
}
