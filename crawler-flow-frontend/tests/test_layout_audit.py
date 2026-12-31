"""Data-rich responsive layout regression for all 25 registered React routes.

Fixtures are deliberately synthetic and intercepted at the browser boundary: no real service or mutation.
Checks compare actual browser Range rectangles, not text length or CSS declarations alone.
"""
import os
import re
import time
import unittest
from pathlib import Path
from urllib.parse import urlsplit
from playwright.sync_api import expect
import test_react_smoke as smoke

STAMP="2026-12-31 10:31:38"
LONG_URL="https://example.invalid/api/v2/authorized/catalog/"+"long-path-segment-"*11+"?page=123456789"
LONG_NAME="跨区域数据采集长名称验收-"+("example-long-workflow-"*5)
LONG_USER="operator-"+"long-login-name-"*5
LONG_REMARK="离线布局长文本检查："+LONG_URL
FLOW={**smoke.FLOW,"name":LONG_NAME,"createDate":STAMP,"lastExecuteTime":STAMP,"nextExecuteTime":STAMP,"executeCount":12345678,"cron":"0 0/15 1,2,3,4,5 * * ?"}
RUN={**smoke.RUN,"flowName":LONG_NAME,"startTime":STAMP,"endTime":STAMP,"durationMs":103,"outputCount":123456789,"savedCount":12345678,"storageStatus":"TRUNCATED","triggerType":"REST"}
SOURCE={"id":"layout-source","name":"离线长名称数据源 "+LONG_NAME,"driverClassName":"com.mysql.cj.jdbc.Driver","createDate":STAMP,"jdbcUrl":"jdbc:mysql://example.invalid:3306/"+("long_schema_"*9),"username":LONG_USER}
ALERT={"id":"layout-alert","ruleId":"layout-rule","ruleName":"累计高延迟告警","flowId":FLOW["id"],"flowName":LONG_NAME,"level":"CRITICAL","message":LONG_REMARK,"status":"OPEN","notified":"1","createDate":STAMP}
ENV={
 "/dashboard/stats":{**smoke.DASHBOARD,"recentExecutions":[RUN,{**RUN,"id":"layout-fail","status":"FAILED","storageStatus":"FAILED"}]},
 "/crawler/executions/stats":{**smoke.ENVELOPES["/crawler/executions/stats"],"avgDurationMs":103,"outputTotal":123456789},
 "/crawler/executions/tasks":{**smoke.ENVELOPES["/crawler/executions/tasks"],"queuePayloadProtection":"ENCRYPTED","timezone":"America/Argentina/Buenos_Aires","items":[{"executionId":"layout-run","flowName":LONG_NAME,"state":"RUNNING","nodeName":"解析列表 "+LONG_NAME,"completedNodes":123456,"outputCount":12345678,"startedAt":int(time.time()*1000)-123456000,"triggerType":"REST","admissionLimited":True}]},
 "/crawler/workspace/calendar":{**smoke.ENVELOPES["/crawler/workspace/calendar"],"timezone":"America/Argentina/Buenos_Aires","flows":[{**FLOW,"timezone":"Asia/Shanghai","days":[["09:00","09:15","09:30"]]*7}],"conflictCoverage":{**smoke.ENVELOPES["/crawler/workspace/calendar"]["conflictCoverage"]},"conflicts":[{"instant":"2026-12-31T02:31:38Z","participants":[{"id":FLOW["id"],"name":LONG_NAME,"localTime":STAMP,"timezone":"Asia/Shanghai"},{"id":"other","name":"目录采集B","localTime":STAMP,"timezone":"Asia/Shanghai"}]}]},
 "/crawler/workspace/labels":[{"id":FLOW["id"],"folder":"演示长分组-"+LONG_NAME,"tags":"长标签一,"+LONG_NAME,"pinned":True}],
 "/crawler/workspace/favorites":[],
 "/crawler/other":[FLOW],
 "/crawler/credentials/expiry":{"expiredCount":1,"expiringCount":0,"warnDays":7,"items":[{"name":"离线长凭据","expiryStatus":"expired","expiresAt":STAMP}]},
 "/crawler/credentials":{"keyConfigured":True,"warnDays":7,"items":[{"id":"layout-credential","name":"离线凭据 "+LONG_NAME,"remark":LONG_REMARK,"type":"header","domain":"example.invalid","masked":"••••••••••••","allowedFlows":FLOW["id"],"enabled":"1","expiryStatus":"expiring","expiresAt":STAMP,"daysLeft":1,"lastProbeStatus":"unknown","lastProbeAt":STAMP,"probeFailCount":2}]},
 "/crawler/rate-limits":[{"id":"layout-rate","domain":"example.invalid","qps":123456,"intervalMs":103,"effectiveIntervalMs":103,"remark":LONG_REMARK,"enabled":"1"}],
 "/crawler/proxies/health":[{"display":"http://example.invalid:8080","source":"全局配置","enabled":"1","health":"UNKNOWN","latencyMs":103,"checkedAt":STAMP,"healthMessage":LONG_REMARK}],
 "/crawler/api-keys":[{"id":"layout-key","name":"离线 API "+LONG_NAME,"rateLimitPerMin":1234567,"createDate":STAMP,"lastUsedDate":STAMP,"enabled":"1"}],
 "/alerts/summary":{"openCount":1,"todayCount":1,"latest":[ALERT]},
 "/alerts/rules":[{"id":"layout-rule","name":"累计高延迟告警","flowId":FLOW["id"],"type":"SLOW_EXECUTION","threshold":103,"windowMinutes":10,"minSamples":123,"cooldownMinutes":30,"enabled":"1"}],
 "/alerts/routing":{"members":[LONG_USER],"routes":[]},
 "/alerts/records/owners":[],
 "/alerts/records/delivery":{"attempts":123,"last_attempt":STAMP,"next_retry":STAMP,"last_error":LONG_REMARK,"process_note":LONG_REMARK,"handled_by":LONG_USER,"resolved_at":STAMP},
 "/platform/tenants":[{"code":"default","name":"离线长租户 "+LONG_NAME,"enabled":"1","monthlyQuotaCny":12345678.9,"createDate":STAMP}],
 "/platform/usage":[{"tenantId":"default","month":"2026-12","executions":12345678,"aiCalls":123456,"pushCount":123456,"workerDispatches":123456,"estimatedCostCny":123456.7890}],
 "/platform/workers":[{"id":"layout-worker","name":LONG_NAME,"endpoint":LONG_URL,"capabilities":LONG_REMARK,"status":"ONLINE","loadPct":96.3,"lastHeartbeat":STAMP,"heartbeatAgeSeconds":103}],
 "/platform/push/devices":[{"id":"layout-device","username":LONG_USER,"platform":"webhook","endpoint":LONG_URL,"enabled":True,"createDate":STAMP,"hasSecret":False}],
 "/platform/market":[{"id":"layout-market","name":"离线市场 "+LONG_NAME,"type":"flow","description":LONG_REMARK,"tags":LONG_NAME,"author":LONG_USER,"version":"123.456.789","downloads":12345678,"rating":4.99,"tenantId":"default","visibility":"private"}],
 "/ai/config":{"mode":"local","enabled":False,"provider":"local","baseUrl":LONG_URL,"model":"authorized-local-"+LONG_NAME,"cryptoKeyConfigured":True},
 "/selector-health/summary":{"todayChecks":123456,"todayAnomalies":1,"openAlerts":1,"scheduledEnabled":True,"intervalMinutes":15,"dropRatio":0.3,"cooldownMinutes":12},
 "/selector-health/flows":[{"flowId":FLOW["id"],"flowName":LONG_NAME,"selectorCount":123456,"url":LONG_URL,"lastStatus":"HEALTHY","lastCheckTime":STAMP}],
 "/selector-health/history":{"content":[{"id":"layout-check","status":"ERROR","flowName":LONG_NAME,"nodeName":"读取列表","selector":".authorized-"+"long-selector-"*9,"matchCount":123,"baselineCount":1234567,"message":LONG_REMARK,"triggerType":"MANUAL","createDate":STAMP}],"totalElements":1},
 "/crawler/workspace/monitor":{"version":"1.2.3-long-build-id-"+LONG_NAME,"cpu":0.9876,"heapUsed":1234567890,"heapMax":12345678901,"connections":12345,"maxConnections":1234567,"threads":123456,"storage":9876543210,"active":12345,"maxConcurrent":1234567,"queued":12345,"queueCapacity":1234567,"uptime":987654321,"schedulerEnabled":True,"selectorEnabled":True,"timezone":"America/Argentina/Buenos_Aires","maxRows":1234567,"durableWaiting":True,"queuePayloadProtection":"ENCRYPTED","now":1767177098000},
 "/crawler/workspace/monitor/series":[{"sampled":1767177098000,"cpu":97.2,"heap":1024,"threads":123456,"connections":456}],
 "/auth/users/permissions":[{"role":"editor","grants":["edit"],"defaults":["edit"],"allowed":["edit","run"]},{"role":"operator","grants":["run"],"defaults":["run"],"allowed":["run"]},{"role":"viewer","grants":[],"defaults":[],"allowed":[]}],
 "/auth/audit/changes":[{"id":"layout-change","actor":LONG_USER,"action":"保存编排","subject_id":FLOW["id"],"created_at":STAMP,"changes":{"endpoint":[LONG_URL,LONG_URL+"updated"]}}],
 "/crawler/workspace/trash":[{"id":"layout-trash","name":LONG_NAME,"deleted_by":LONG_USER,"deleted_at":STAMP,"cron":FLOW["cron"]}],
 "/crawler/workspace/purge-preview":{"id":"layout-trash","name":LONG_NAME,"deleted_at":STAMP,"versions":123,"checkpoints":123,"runs":123456,"outputs":12345678},
 "/crawler/versions":[{"versionNo":12,"name":LONG_NAME,"remark":LONG_REMARK,"createdBy":LONG_USER,"createDate":STAMP,"cron":FLOW["cron"],"xmlLength":123456789}],
 "/crawler/version/diff":{"nodesFrom":123456,"nodesTo":123457,"edgesFrom":123456,"edgesTo":123457,"linesAdded":123456789,"linesRemoved":123456789,"sizeFrom":123456789,"sizeTo":123456789,"shapesFrom":{"start":1},"shapesTo":{"start":1}},
 "/crawler/version":{"xml":smoke.FLOW_XML},
 "/datasource/get":SOURCE,
 "/datasource/usage":{"usageCount":123456,"otherTenantCount":12,"health":{"status":"OK","durationMs":103,"checkedAt":STAMP,"automatic":"1","checkMinutes":15,"failureCount":0},"flows":[{"id":FLOW["id"],"name":LONG_NAME,"archived":False}]},
 "/crawler/workspace/schedule-policy":{"timezone":"America/Argentina/Buenos_Aires","weekdays":"1,2,3,4,5","misfirePolicy":"skip","nextTimes":[STAMP]*5},
 "/crawler/recent5TriggerTime":[STAMP]*5,
 "/templates/preview":{"xml":smoke.FLOW_XML,"description":LONG_REMARK},
 "/crawler/data-center/datasets":[{"id":FLOW["id"],"name":LONG_NAME,"enabled":"1","savedRows":123456789,"batches":1234567,"dataBytes":1234567890,"firstSaved":STAMP,"lastSaved":STAMP}],
 "/crawler/data-center/executions":[{**RUN,"savedRows":12345678}],
 "/crawler/data-center/rows":{"rows":[{"URL":LONG_URL,"日期":STAMP,"耗时":"103 ms","请求方法":"POST","状态":"部分成功","说明":LONG_REMARK}],"total":1,"savedRows":12345678,"fields":["URL","日期","耗时","请求方法","状态","说明"],"page":1,"pageSize":50,"serverSide":True}
}
RAW={
 "/crawler/list":{"content":[FLOW],"totalElements":1,"totalPages":1},
 "/crawler/executions":{"content":[RUN],"totalElements":1,"totalPages":1},
 "/datasource/all":[SOURCE],
 "/auth/users":[{"username":LONG_USER,"tenantId":"default","role":"editor","enabled":"1","createDate":STAMP,"lastLogin":STAMP}],
 "/auth/audit":{"rows":[{"id":"layout-audit","username":LONG_USER,"action":"保存编排","target":LONG_NAME,"detail":LONG_REMARK,"ip":"127.0.0.1","createDate":STAMP}],"total":1},
 "/alerts/records":{"content":[ALERT],"totalElements":1,"totalPages":1},
 "/templates":[{"file":"layout.json","name":"离线模板 "+LONG_NAME,"description":LONG_REMARK,"tags":["离线演示",LONG_NAME]}],
 "/crawler/grammers":[{"function":"authorized.functions."+LONG_NAME,"method":"parse","comment":LONG_REMARK,"example":LONG_URL,"returns":["string"]}]
}

# Each route's nonempty fixture marker is awaited before measuring (not just skeleton visibility).
ROUTES=[
 ("dashboard","8,264"), # overridden below to the data-rich total
 ("tasks",LONG_NAME),("scheduler",LONG_NAME),("workflow",LONG_NAME),
 ("editor?id=demo-flow",None),("templates","离线模板"),("market","离线市场"),("functions","authorized.functions."),
 ("ai","API 地址"),("data-center","请求方法"),("datasource","离线长名称数据源"),
 ("executions",LONG_NAME),("alerts","累计高延迟告警"),("selector-health",LONG_NAME),
 ("mobile",LONG_NAME),("monitor","连续运行"),("security","离线凭据"),
 ("trash",LONG_NAME),("users",LONG_USER),("audit",LONG_USER),("platform","离线长租户"),
 ("versions?id=demo-flow&name="+LONG_NAME,LONG_NAME),("datasource-edit?id=layout-source","JDBC 连接地址"),
 ("datasource-schema?id=layout-source","最近检查"),("editCron?id=demo-flow","最近 5 次触发")
]

LAYOUT_JS=r"""() => {
  const root=document.querySelector('.cf-main'), issues=[];
  const visible=e=>{const r=e.getBoundingClientRect(); return r.width>0&&r.height>0&&getComputedStyle(e).visibility!=='hidden'};
  if(document.documentElement.scrollWidth>innerWidth+1)issues.push('document horizontal overflow');
  if(root.scrollWidth>root.clientWidth+1)issues.push('workbench horizontal overflow: '+(root.scrollWidth-root.clientWidth));
  const scopes=[root,...document.querySelectorAll('[role="dialog"]')].filter(visible);
  for(const scope of scopes){
    const candidates=scope.querySelectorAll('.cf-complete-header,.cf-complete-actions,.cf-complete-fields,.cf-complete-field,.cf-complete-metrics,.cf-native-metrics,.cf-native-filter,.cf-native-actions,.semi-card-header,.semi-card-body,.semi-modal-body,.semi-modal-footer,.cf-workflow-filter');
    for(const e of candidates){
      if(!visible(e)||e.closest('.cf-complete-table-wrap,.cf-native-table,.cf-workflow-table,.semi-table-wrapper'))continue;
      if(e.scrollWidth>e.clientWidth+2)issues.push((e.className||e.tagName)+' overflows '+(e.scrollWidth-e.clientWidth)+'px: '+e.textContent.trim().slice(0,60));
    }
    const token=/\b(?:\d{4}[-/]\d{1,2}[-/]\d{1,2}[ T]\d{1,2}:\d{2}(?::\d{2})?|GET|POST|PUT|PATCH|DELETE|HEAD|OPTIONS|RUNNING|SUCCESS|FAILED|PAUSED|\d[\d,.]*\s(?:ms|s|KB|MB|GB))\b|\d[\d,.]*\s(?:行|次|秒|分钟)|已启用|已停用|部分成功|已暂停|运行中|未处理/g;
    for(const e of scope.querySelectorAll('td,.cf-complete-metrics strong,.cf-native-number,.semi-tag-content,.cf-metric-value,.cf-flow-detail small,.cf-flow-name time')){
      if(!visible(e))continue;
      const walker=document.createTreeWalker(e,NodeFilter.SHOW_TEXT);
      while(walker.nextNode()){
        const n=walker.currentNode; if(!n.parentElement||!visible(n.parentElement)||n.parentElement.closest('.cf-cell-expanded'))continue;
        for(const m of n.textContent.matchAll(token)){
          const range=document.createRange();range.setStart(n,m.index);range.setEnd(n,m.index+m[0].length);
          const rects=[...range.getClientRects()].filter(x=>x.width>0&&x.height>0);
          if(rects.length>1&&Math.max(...rects.map(x=>x.y))-Math.min(...rects.map(x=>x.y))>3)issues.push('split token '+m[0]+' in '+e.textContent.trim().slice(0,85));
        }
      }
    }
  }
  return [...new Set(issues)].slice(0,40);
}"""

class LayoutAudit(smoke.ReactSmoke):
    def serve(self,route):
        p=urlsplit(route.request.url).path
        if urlsplit(route.request.url).hostname=="127.0.0.1" and route.request.method=="GET":
            if p in RAW:return route.fulfill(json=RAW[p])
            if p in ENV:return route.fulfill(json={"code":1,"data":ENV[p]})
        super().serve(route)

    def inspect(self, name,width):
        issues=self.page.evaluate(LAYOUT_JS)
        if self.page.get_by_text("模块加载失败，请刷新重试。",exact=False).count():
            issues.append("route rendered error boundary")
        if self.errors:
            issues.extend("JS error: "+e for e in self.errors)
        print(f"{width} {name}: {issues or 'OK'}",flush=True)
        if os.getenv("CRAWLER_LAYOUT_DIR") and (issues or name in {"dashboard","monitor","users","workflow","audit","scheduler","data-center","platform-workers","security","datasource-modal"}):
            path=Path(os.environ["CRAWLER_LAYOUT_DIR"]);path.mkdir(parents=True,exist_ok=True)
            self.page.screenshot(path=path/(str(width)+"-"+name.split("?")[0]+".png"),animations="disabled")
        return [f"{width} {name}: {e}" for e in issues]

    def test_all_routes(self):
        found=[]
        for width in (1440,1100,390):
            self.page.set_viewport_size({"width":width,"height":900 if width==1440 else 844 if width==390 else 750})
            for route,marker in ROUTES:
                self.errors.clear()
                try:
                    self.visit(route)
                    if route.startswith("editor?"):
                        expect(self.page.frame_locator('iframe[title="完整流程编辑器"]').locator(".gf-flow-node")).to_have_count(6)
                    elif route=="dashboard":
                        expect(self.page.get_by_text("123,456,789",exact=True)).to_be_visible()
                    elif marker:
                        expect(self.page.locator(".cf-main").get_by_text(marker,exact=False).first).to_be_attached(timeout=10000)
                    if route=="scheduler":
                        self.page.get_by_text("查看同刻触发明细",exact=False).click()
                    # Two frames for any queued layout updates.
                    self.page.evaluate("() => new Promise(r=>requestAnimationFrame(()=>requestAnimationFrame(r)))")
                    found.extend(self.inspect(route,width))
                    if route=="platform":
                        for button,name in [("Worker 与派发","platform-workers"),("设备与推送","platform-push"),("数据血缘与质量","platform-governance")]:
                            self.page.get_by_role("button",name=button,exact=True).click()
                            self.page.wait_for_timeout(80)
                            found.extend(self.inspect(name,width))
                    if route=="audit":
                        self.page.get_by_role("button",name="查看变更",exact=True).click()
                        expect(self.page.get_by_text("保存编排 · "+LONG_USER,exact=True)).to_be_attached()
                        found.extend(self.inspect("audit-changes",width))
                    if route.startswith("versions?"):
                        self.page.get_by_role("button",name="与当前对比").click()
                        expect(self.page.get_by_text("节点数",exact=True)).to_be_attached()
                        found.extend(self.inspect("versions-diff",width))
                    if route=="ai":
                        for button in ["选择器修复","清洗建议","失败诊断"]:
                            self.page.get_by_role("button",name=button,exact=True).click()
                            found.extend(self.inspect("ai-"+button,width))
                except Exception as e:
                    found.append(f"{width} {route}: {str(e)[:600]}")
                    print(found[-1],flush=True)
        self.assertEqual(found,[],"\n".join(found))

    def test_modal_layout(self):
        found=[]
        for width in (1440,1100,390):
            self.page.set_viewport_size({"width":width,"height":844})
            for route,button,dialog,name in [
              ("datasource","引用 / 健康","引用与健康","datasource-modal"),
              ("users","新建用户","新建用户","users-modal"),
              ("workflow","整理","整理流程","workflow-modal"),
              ("workflow","导入流程","导入流程","import-modal"),
              ("templates","配置预览","模板配置预览","templates-modal"),
              ("tasks","暂停","暂停任务","tasks-modal"),
              ("alerts","投递详情","通知投递与处理记录","alerts-modal"),
              ("trash","永久清除","永久清除流程定义","trash-modal")]:
                self.errors.clear()
                self.visit(route)
                self.page.get_by_role("button",name=button,exact=True).first.click()
                modal=self.page.get_by_role("dialog",name=re.compile(dialog));expect(modal).to_be_visible()
                if route=="datasource":expect(modal.get_by_text("最近检测",exact=False)).to_be_visible()
                if route=="alerts":expect(modal.get_by_text("最近投递",exact=False)).to_be_visible()
                found.extend(self.inspect(name,width))
                self.page.keyboard.press("Escape")
        self.assertEqual(found,[],"\n".join(found))


if __name__=="__main__":
    suite=unittest.TestSuite(LayoutAudit(n) for n in ("test_all_routes","test_modal_layout"))
    result=unittest.TextTestRunner(verbosity=2).run(suite)
    raise SystemExit(0 if result.wasSuccessful() else 1)
