package org.crawler.flow.core.render;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RenderServiceTest {
    private RenderDriver driver(String name) {
        return new RenderDriver() {
            public String name() { return name; }
            public boolean available() { return true; }
            public RenderResult render(RenderOptions options) {
                return new RenderResult("sample", options.url, 200, "isolated".equals(name) ? "playwright" : name, Map.of());
            }
        };
    }

    @Test void dynamicSampleCannotSilentlyFallBackToStaticHtml() throws Exception {
        RenderOptions opts = new RenderOptions();
        opts.driver = "playwright";
        RenderService service = new RenderService(List.of(driver("http")));
        assertEquals("http", service.render(opts).driver); // Existing flows retain the original behavior.
        opts.requireDynamic = true;
        assertThrows(IllegalStateException.class, () -> service.render(opts));
        RenderService installed = new RenderService(List.of(driver("http"), driver("isolated")));
        assertEquals("playwright", installed.render(opts).driver);
        opts.driver = "http";
        assertThrows(IllegalStateException.class, () -> installed.render(opts));
    }
}
