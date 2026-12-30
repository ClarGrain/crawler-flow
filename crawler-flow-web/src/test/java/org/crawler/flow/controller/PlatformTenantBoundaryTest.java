package org.crawler.flow.controller;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import org.crawler.flow.core.service.PlatformService;
import org.crawler.flow.core.service.ExecutionQueueService;
import org.crawler.flow.core.service.CrawlerFlowService;
import org.crawler.flow.core.service.WorkspacePolicy;
import org.crawler.flow.core.model.CrawlerFlow;
import org.crawler.flow.core.model.ExecutionRecord;
import java.util.Date;
import java.util.Set;
import org.crawler.flow.security.AuthInterceptor;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class PlatformTenantBoundaryTest {
    static HttpServletRequest principal(String username, String role, String tenant) {
        Map<String, String> attributes = Map.of(AuthInterceptor.SESSION_USER, username,
                AuthInterceptor.SESSION_ROLE, role, AuthInterceptor.SESSION_TENANT, tenant);
        HttpSession session = (HttpSession) Proxy.newProxyInstance(HttpSession.class.getClassLoader(),
                new Class[]{HttpSession.class}, (proxy, method, args) ->
                        method.getName().equals("getAttribute") ? attributes.get(args[0]) : null);
        return (HttpServletRequest) Proxy.newProxyInstance(HttpServletRequest.class.getClassLoader(),
                new Class[]{HttpServletRequest.class}, (proxy, method, args) ->
                        method.getName().equals("getSession") ? session : null);
    }

    static class RecordingPlatform extends PlatformService {
        String tenant, username, body;
        int adminCalls, dispatchRecords;
        boolean withinQuota = true;
        RecordingPlatform() { super(null); }
        @Override public List<Map<String, Object>> listTenants(String scope) { tenant = scope; return List.of(); }
        @Override public List<Map<String, Object>> usageList(String month, String scope) { tenant = scope; return List.of(); }
        @Override public Map<String, Object> createTenant(String code, String name) { adminCalls++; return Map.of(); }
        @Override public Map<String, Object> setTenantQuota(String code, double quota) { adminCalls++; return Map.of(); }
        @Override public String auditExportCsv(String keyword) { adminCalls++; return "audit"; }
        @Override public List<Map<String, Object>> pushList(String scope, String user) { tenant = scope; username = user; return List.of(); }
        @Override public Map<String, Object> pushRegister(String user, String type, String endpoint, String secret, String scope) {
            tenant = scope; username = user; return Map.of();
        }
        @Override public List<Map<String, Object>> pushDispatch(String title, String text, String scope, String user) {
            tenant = scope; username = user; body = text; return List.of();
        }
        @Override public List<Map<String, Object>> lineageList(String flowId, Integer limit, String scope) {
            tenant = scope; return List.of();
        }
        @Override public String lineageExportCsv(String flowId, String scope) { tenant = scope; return ""; }
        @Override public Map<String, Object> qualityScore(String executionId, String scope) { tenant = scope; return Map.of(); }
        @Override public boolean quotaCheck(String scope) { tenant = scope; return withinQuota; }
        @Override public void recordAcceptedQueueDispatch(String executionId, String flowId, String scope) {
            assertEquals("record-accepted", executionId); assertEquals("flow", flowId);
            tenant = scope; dispatchRecords++;
        }
    }

    @Test void onlyDefaultTenantAdministratorCanSeeAndChangeGlobalManagementData() {
        RecordingPlatform service = new RecordingPlatform();
        PlatformController controller = new PlatformController(service, null, null, null);
        for (HttpServletRequest req : List.of(principal("alice", "admin", "acme"),
                principal("bob", "editor", "default"), principal("viewer", "viewer", "other"))) {
            String scope = PlatformController.tenant(req);
            controller.tenants(req); assertEquals(scope, service.tenant);
            controller.usage(null, req); assertEquals(scope, service.tenant);
            assertThrows(RuntimeException.class, () -> controller.createTenant(Map.of("code", "new", "name", "new"), req));
            assertThrows(RuntimeException.class, () -> controller.setTenantQuota(Map.of("code", "other", "monthlyQuotaCny", 12), req));
            assertThrows(RuntimeException.class, () -> controller.auditExportCsv(null, req));
        }
        assertEquals(0, service.adminCalls);
        assertEquals(403, controller.denied().getStatusCode().value());
        HttpServletRequest admin = principal("root", "admin", "default");
        controller.tenants(admin); assertNull(service.tenant);
        controller.usage(null, admin); assertNull(service.tenant);
        controller.createTenant(Map.of("code", "new", "name", "new"), admin);
        controller.setTenantQuota(Map.of("code", "new", "monthlyQuotaCny", 12), admin);
        controller.auditExportCsv(null, admin);
        assertEquals(3, service.adminCalls);
    }

    @Test void platformResourceRequestsAlwaysUseSessionTenantAndPushAccount() {
        RecordingPlatform service = new RecordingPlatform();
        PlatformController controller = new PlatformController(service, null, null, null);
        HttpServletRequest req = principal("alice", "editor", "acme");
        controller.pushDevices(req);
        assertEquals("acme", service.tenant);
        assertEquals("alice", service.username);
        controller.pushRegister(Map.of("tenantId", "other", "username", "bob",
                "platform", "web", "endpoint", "https://example.com"), req);
        assertEquals("acme", service.tenant);
        assertEquals("alice", service.username);
        controller.pushTest(Map.of("tenantId", "other", "username", "bob", "content", "test"), req);
        assertEquals("acme", service.tenant);
        assertEquals("alice", service.username);
        assertEquals("test", service.body);
        controller.lineage(null, 10, req);
        assertEquals("acme", service.tenant);
        controller.lineageExportCsv(null, req);
        assertEquals("acme", service.tenant);
        controller.quality("other-execution", req);
        assertEquals("acme", service.tenant);
    }
    @Test void actualQueueAcceptanceIsRequiredBeforeAccountingAndReturnsARealExecutionId() {
        RecordingPlatform service = new RecordingPlatform();
        CrawlerFlowService flows = new CrawlerFlowService() {
            @Override public void assertTenant(String id, String scope) {
                if (!"flow".equals(id) || !"acme".equals(scope)) throw new IllegalArgumentException("foreign flow");
            }
            @Override public CrawlerFlow get(String id) {
                CrawlerFlow flow = new CrawlerFlow("flow","test");
                flow.setXml("<root/>");
                return flow;
            }
        };
        WorkspacePolicy policy = new WorkspacePolicy(null) {
            @Override public Set<String> grants(String tenant, String role) {
                return "editor".equals(role) ? Set.of("run", "platform") : Set.of("platform");
            }
        };
        class Queue extends ExecutionQueueService implements AutoCloseable {
            int calls;
            boolean fail, reuse;
            Queue() { super(null, null, null, 1, 1, false, "", "skip"); }
            @Override public Map<String, Object> submit(CrawlerFlow flow, String trigger, Date next, Map<String, Object> params) {
                calls++;
                assertEquals("flow", flow.getId());
                assertEquals(ExecutionRecord.TRIGGER_MANUAL, trigger);
                if (fail) throw new IllegalStateException("queue full");
                return Map.of("executionId", "record-accepted", "state", "QUEUED", "reused", reuse);
            }
            @Override public boolean durableWaiting() { return true; }
        }
        try (Queue queue = new Queue()) {
            PlatformController controller = new PlatformController(service, flows, queue, policy);
            HttpServletRequest req = principal("alice", "editor", "acme");
            assertThrows(IllegalArgumentException.class, () -> controller.workerDispatch(Map.of("flowId", "foreign"), req));
            assertThrows(RuntimeException.class, () -> controller.workerDispatch(Map.of("flowId", "flow"),
                    principal("reader", "viewer", "acme")));
            service.withinQuota = false;
            assertThrows(IllegalArgumentException.class, () -> controller.workerDispatch(Map.of("flowId", "flow"), req));
            assertEquals(0, queue.calls);
            assertEquals(0, service.dispatchRecords);
            service.withinQuota = true;
            queue.fail = true;
            assertThrows(IllegalStateException.class, () -> controller.workerDispatch(Map.of("flowId", "flow"), req));
            assertEquals(0, service.dispatchRecords);
            queue.fail = false;
            assertThrows(IllegalArgumentException.class, () -> controller.workerDispatch(Map.of("flowId", "flow", "workerId", "fake"), req));
            var accepted = controller.workerDispatch(Map.of("flowId", "flow", "tenantId", "other"), req).getData();
            assertEquals("record-accepted", accepted.get("executionId"));
            assertEquals("QUEUE", accepted.get("dispatchMode"));
            assertEquals(true, accepted.get("dispatched"));
            assertEquals(false, accepted.get("targetedWorker"));
            assertEquals(true, accepted.get("durableWaiting"));
            assertEquals(true, accepted.get("accountingRecorded"));
            assertEquals("acme", service.tenant);
            assertEquals(1, service.dispatchRecords);
            queue.reuse = true;
            assertEquals(true, controller.workerDispatch(Map.of("flowId", "flow"), req).getData().get("reused"));
            assertEquals(1, service.dispatchRecords);
        }
    }

}
