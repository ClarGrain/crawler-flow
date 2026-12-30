package org.crawler.flow.core.service;

import org.crawler.flow.model.CrawlerNode;

import java.util.Locale;
import java.util.Set;

/** Retry only operations known to be read-only or explicitly certified idempotent. */
public final class RetrySafetyPolicy {
    private static final Set<String> READ_METHODS=Set.of("GET","HEAD","OPTIONS");
    private static final Set<String> PURE_SHAPES=Set.of("start","condition","pagination","delay","variable",
        "fieldMap","listTools","regexExtract","rowExtract","transform","dedup","output");

    private RetrySafetyPolicy() {}

    public static boolean allows(String shape,CrawlerNode node) {
        // Explicit opt-in is a per-node contract with the external service. Never infer it from status codes.
        if ("1".equals(node.getStringJsonValue("retry-idempotent"))) return true;
        if ("request".equals(shape)||"jsonApi".equals(shape)) {
            String method=node.getStringJsonValue("method");
            return READ_METHODS.contains(method==null||method.isBlank()?"GET":method.trim().toUpperCase(Locale.ROOT));
        }
        // SQL and callbacks, writable HTTP, file outputs, arbitrary functions and plugins are not presumed safe.
        return shape!=null && PURE_SHAPES.contains(shape);
    }
}
