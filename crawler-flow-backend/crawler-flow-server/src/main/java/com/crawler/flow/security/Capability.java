package com.crawler.flow.security;

import java.util.Set;

/** UI 功能与服务端操作的对应关系，保留原管理接口上的独立限制。 */
final class Capability {
    private Capability(){}
    static String of(String path,String method) {
        boolean write=!"GET".equalsIgnoreCase(method) && !"HEAD".equalsIgnoreCase(method);
        if(path.startsWith("/crawler/workspace/purge") || path.startsWith("/auth/users/permissions")
            || path.equals("/crawler/data-center/cleanup") || path.startsWith("/crawler/workspace/monitor")) return "admin";
        if(Set.of("/crawler/executions/resume-selected","/crawler/executions/resume-selected/preflight").contains(path))return "run";
        if(path.matches("/crawler/executions/[^/]+/requests(?:/[^/]+)?"))return "trace";
        if(path.startsWith("/crawler/editor/") && write)return "edit";
        if(path.equals("/crawler/workspace/batch-status"))return "schedule";
        if(path.equals("/crawler/workspace/schedule-policy") && write)return "edit";
        if(path.equals("/crawler/data-center/policies") && write || path.equals("/crawler/data-center/archive"))return "export";
        if(path.equals("/crawler/data-center/change-rule") && write)return "rule";
        if(path.startsWith("/crawler/data-center/") && path.endsWith("/download"))return "export";
        if(path.startsWith("/datasource/schema/"))return "source";
        if(path.startsWith("/crawler/executions/") && path.matches(".*/(resume|cancel|pause|unpause)$")
                || path.startsWith("/crawler/run") && !path.equals("/crawler/run-history")
                || path.startsWith("/rest/run/") || path.equals("/crawler/workspace/prioritize")
                || path.equals("/crawler/trials/promote") || path.startsWith("/selector-health/check")) return "run";
        if(Set.of("/crawler/start","/crawler/stop").contains(path))return "schedule";
        if(path.equals("/crawler/remove") || path.equals("/crawler/workspace/restore"))return "remove";
        if(path.startsWith("/crawler/") && (path.matches(".*/outputs[.](csv|jsonl|xlsx)")||
                path.startsWith("/crawler/export-tasks") || path.contains("/export.") || path.equals("/crawler/export")))return "export";
        if(path.equals("/crawler/data-center/quality-rule") && write)return "quality";
        if(path.startsWith("/alerts/records/") && write && !path.endsWith("/resend"))return "resolve";
        if(path.startsWith("/alerts/") && write)return "rule";
        if(path.startsWith("/datasource/") && (write && !Set.of("/datasource/list","/datasource/get","/datasource/all").contains(path)
                || AuthInterceptor.isMutating(path)))return "source";
        if(path.startsWith("/crawler/credentials/") || path.startsWith("/crawler/rate-limits/") ||
                path.startsWith("/crawler/proxies/") || path.startsWith("/crawler/api-keys"))
            return write||AuthInterceptor.isMutating(path)?"credential":null;
        if(path.startsWith("/ai/") && write)return "ai";
        if(path.startsWith("/platform/") && write)return "platform";
        if(path.startsWith("/crawler/workspace/drafts") || path.startsWith("/crawler/drafts"))return "edit";
        return AuthInterceptor.isMutating(path,method)?"edit":null;
    }
}
