"""Browser smoke tests for the built React workbench. All API calls are local fixtures."""
import os
import json
import re
import socket
import subprocess
import time
from urllib.request import urlopen
import unittest
from pathlib import Path
from urllib.parse import urlsplit, parse_qs
from playwright.sync_api import expect, sync_playwright

DIST = Path(__file__).resolve().parents[1] / "dist"
BASE = "http://127.0.0.1"
FLOW_XML = json.loads(next((Path(__file__).resolve().parents[2]/"docs"/"templates").glob("09-*.json")).read_text())["xml"]
AUTH = {"authEnabled": True, "username": "离线演示管理员", "role": "admin", "tenantId": "default",
        "permissions": ["view", "edit", "run", "trace", "admin", "export"]}
FLOW = {"id": "demo-flow", "name": "示例图书目录采集", "enabled": "1", "cron": "0 0 9 * * ?",
        "folder": "演示流程", "tag": "图书", "tenantId": "default", "createDate": "2026-11-19 10:22:30"}
RUN = {"id": "demo-run", "flowId": "demo-flow", "flowName": "示例图书目录采集",
       "status": "SUCCESS", "startTime": "2026-12-30 09:00:00", "durationMs": 1280,
       "outputCount": 126, "triggerType": "MANUAL", "savedCount": 31, "storageStatus": "TRUNCATED"}
SHARE_ID = "a" * 32
WIDE_OUTPUT = {**{f"field_{i}":f"真实响应字段值-{i}" for i in range(16)}, "_row":"用户数据的_row字段"}
DASHBOARD = {"flowTotal": 8, "flowEnabled": 5, "dataSourceTotal": 3, "todayTotal": 12,
             "todaySuccessRate": .92, "alerts": {"openCount": 1}, "recentExecutions": [RUN],
             "last7Days": [{"date": f"2026-12-{d}", "total": i + 6, "success": i + 5, "failed": 1}
                           for i, d in enumerate(range(24, 31))], "failureTopFlows": []}
def fixture_shapes():
    # Use the real shape definitions, without starting any executor. Native icon rendering
    # relies on the shape name; the actual image is used for custom-node fallback.
    base=Path(__file__).resolve().parents[2]/"crawler-flow-backend"/"crawler-flow-core"/"src"/"main"/"java"/"com"/"crawler"/"flow"/"core"/"executor"/"shape"
    values={}
    for source in base.glob("*.java"):
        text=source.read_text()
        name=re.search(r'shape\.setName\("([^"]+)"\)',text)
        title=re.search(r'shape\.setTitle\("([^"]+)"\)',text)
        image=re.search(r'shape\.setImage\("([^"]+)"\)',text)
        compact=re.search(r'NativeNodeSupport\.shape\("([^"]+)",\s*"([^"]+)"\)',text)
        if name and title:
            values[name.group(1)]={"name":name.group(1),"title":title.group(1),"label":title.group(1),
                                   "image":image.group(1) if image else "resources/orbit.svg"}
        elif compact:
            values[compact.group(1)]={"name":compact.group(1),"title":compact.group(2),"label":compact.group(2),
                                      "image":"resources/orbit.svg"}
    return list(values.values())
SHAPES=fixture_shapes()
ENVELOPES = {
    "/dashboard/stats": DASHBOARD,
    "/crawler/executions/stats": {"total": 63, "successRate": 56/63, "avgDurationMs": 1280, "outputTotal": 8264,
                                  "failed": 7, "byFailureCategory": [{"category":"HTTP_ERROR","label":"HTTP 错误","count":7}]},
    "/crawler/workspace/overview": {"active": 2, "totalActive": 2, "queued": 1, "savedToday": 486,
                                    "savedMinute": 12, "schedulerEnabled": True, "selectorEnabled": True, "slow": []},
    "/crawler/executions/tasks": {"active": 1, "queued": 1, "maxConcurrent": 4, "queueCapacity": 64,
                                  "schedulerEnabled": True, "timezone":"Asia/Shanghai", "queuePayloadProtection":"encrypted",
                                  "items": [{"executionId":"demo-task","flowName":FLOW["name"],"state":"RUNNING","nodeName":"提取书名与价格","completedNodes":2,"outputCount":24},
                                            {"executionId":"demo-queued","flowName":"商品价格摘要","state":"QUEUED","queuePosition":1,"completedNodes":0,"outputCount":0}]},
    "/crawler/workspace/calendar": {"date": "2026-12-30", "schedulerEnabled": True, "timezone": "Asia/Shanghai",
                                    "misfirePolicy": "skip",
                                    "flows": [{"id":"demo-flow","name":FLOW["name"],"cron":"0 0 9 * * ?","timezone":"Asia/Shanghai","enabled":"1",
                                               "days":[["09:00"] for _ in range(7)]},
                                              {"id":"market-sample","name":"商品价格摘要","cron":"0 0 9,15 * * ?","timezone":"Asia/Shanghai","enabled":"1",
                                               "days":[["09:00","15:00"] for _ in range(7)]}],
                                    "conflictCoverage":{"timezone":"Asia/Shanghai","from":"2026-12-30","until":"2027-01-06","requestedUntil":"2027-01-06","checkedEvents":21,"complete":True,"conflictCount":7,"resultsTruncated":False},
                                    "conflicts":[{"instant":"2026-12-30T01:00:00Z","participants":[{"id":"demo-flow","name":FLOW["name"],"localTime":"09:00","timezone":"Asia/Shanghai"},{"id":"market-sample","name":"商品价格摘要","localTime":"09:00","timezone":"Asia/Shanghai"}]}]},
    "/crawler/workspace/labels": [], "/crawler/workspace/favorites": [],
    "/crawler/credentials/expiry": {"expiredCount":1,"expiringCount":0,"warnDays":7,"items":[{"name":"旧凭据待更新","expiryStatus":"expired","expiresAt":"2026-11-01"}]},
    "/crawler/data-center/datasets": [], "/crawler/credentials": {"items":[],"keyConfigured":True},
    "/platform/usage": [], "/platform/workers": [], "/platform/push/devices": [],
    "/platform/market": [], "/selector-health/summary": {}, "/selector-health/flows": [],
    "/ai/config": {"configured": False}, "/crawler/workspace/monitor": {}, "/alerts/summary": {},
}
# Every native route must actually request its endpoint; editor must load the real bundled legacy graph.
ROUTES = {
    "dashboard": "/dashboard/stats", "tasks": "/crawler/executions/tasks", "scheduler": "/crawler/workspace/calendar",
    "executions": "/crawler/executions", "workflow": "/crawler/list", "datasource": "/datasource/all",
    "data-center": "/crawler/data-center/datasets", "security": "/crawler/credentials", "alerts": "/alerts/summary",
    "platform": "/platform/usage", "ai": "/ai/config", "templates": "/templates",
    "functions": "/crawler/grammers", "market": "/platform/market", "monitor": "/crawler/workspace/monitor",
    "selector-health": "/selector-health/summary", "users":"/auth/users", "audit":"/auth/audit", "trash":"/crawler/workspace/trash", "mobile":"/crawler/list",
}
BROWSER = os.getenv("PLAYWRIGHT_EXECUTABLE_PATH")

class ReactSmoke(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        if not (DIST / "index.html").is_file():
            raise RuntimeError("Run npm run build before browser smoke")
        cls.pw = sync_playwright().start()
        cls.browser = cls.pw.chromium.launch(executable_path=BROWSER or None, args=["--no-sandbox", "--disable-dev-shm-usage"])

    @classmethod
    def tearDownClass(cls):
        cls.browser.close()
        cls.pw.stop()

    def setUp(self):
        self.requests, self.errors, self.posts = [], [], []
        self.request_queries=[]
        self.output_loads=0
        self.allow_run = False
        self.role = "admin"
        self.page = self.browser.new_page(viewport={"width":1440,"height":900},reduced_motion="reduce")
        self.addCleanup(self.page.close)
        self.page.on("pageerror", lambda err: self.errors.append(str(err)))
        self.page.route("**/*", self.serve)
        self.page.set_default_timeout(15000)

    def serve(self, route):
        url = urlsplit(route.request.url)
        path = url.path
        if url.hostname != "127.0.0.1":
            return route.abort()
        if path.startswith("/app/") or path == "/":
            return route.fulfill(path=DIST / "index.html", content_type="text/html")
        asset = (DIST / path.lstrip("/")).resolve()
        if DIST.resolve() in asset.parents and asset.is_file():
            return route.fulfill(path=asset)
        if path == "/crawler/shapes":
            return route.fulfill(json=SHAPES)
        if route.request.method not in ("GET", "HEAD"):
            if self.allow_run and path == "/crawler/run" and route.request.method=="POST":
                self.posts.append((path, url.query, route.request.headers.get("x-crawler-csrf")))
                return route.fulfill(json={"code":1,"data":{"executionId":"demo-run"}})
            return route.fulfill(status=403, json={"code":0,"message":"offline fixture: mutations disabled"})
        self.requests.append(path)
        self.request_queries.append((path,parse_qs(url.query)))
        if path == "/auth/me":
            if self.role == "guest":
                return route.fulfill(status=401, json={"code":0,"message":"未登录"})
            return route.fulfill(json={**AUTH,"role":self.role,"permissions":AUTH["permissions"] if self.role=="admin" else ["view"]})
        if path == "/crawler/list":
            return route.fulfill(json={"content":[FLOW],"totalElements":1,"totalPages":1})
        if path == "/crawler/executions":
            rows=[RUN,{**RUN,"id":"demo-failed","flowName":"商品价格摘要","status":"FAILED","durationMs":3317,"outputCount":0,"hasCheckpoint":True,"failureCategory":"HTTP_ERROR","errorMessage":"演示请求失败"}, {**RUN,"id":"demo-running","flowName":"示例网页采集","status":"RUNNING","outputCount":24}]
            params=parse_qs(url.query)
            if params.get("status"):
                rows=[row for row in rows if row["status"]==params["status"][0]]
            return route.fulfill(json={"content":rows[:int(params.get("limit",[20])[0])],"totalElements":len(rows),"totalPages":1})
        if path in ("/crawler/executions/demo-run","/crawler/executions/"+SHARE_ID):
            return route.fulfill(json={"code":1,"data":{**RUN,"id":path.rsplit("/",1)[-1],"qualityJson":json.dumps({"rowCount":126,"fieldCount":17,"duplicateRate":0.13,"fields":[{"name":"field_15","emptyRate":0.25,"distinctCount":4,"topValues":[{"value":"高频实际值","count":3}]}]}),"endTime":"2026-12-30 09:00:01"}})
        if path in ("/crawler/executions/demo-run/outputs","/crawler/executions/"+SHARE_ID+"/outputs"):
            self.output_loads+=1
            if self.output_loads == 1:
                return route.fulfill(json={"code":1,"data":{"rows":[],"total":0,"nextCursor":None}})
            return route.fulfill(json={"code":1,"data":{"rows":[WIDE_OUTPUT],"total":31,"nextCursor":"next-cursor"}})
        if path == "/crawler/data-center/datasets":
            return route.fulfill(json={"code":1,"data":[{"id":"demo-flow","name":FLOW["name"],"enabled":"1","savedRows":31,"batches":2,"dataBytes":2048,"firstSaved":"2026-12-29 08:00:00","lastSaved":"2026-12-30 09:00:01"},{"id":"other-flow","name":"共享统计数据集","savedRows":43,"batches":3,"dataBytes":4096}]})
        if path == "/crawler/data-center/executions":
            return route.fulfill(json={"code":1,"data":[{**RUN,"savedRows":31}]})
        if path == "/crawler/data-center/rows":
            return route.fulfill(json={"code":1,"data":{"rows":[WIDE_OUTPUT],"total":1,"savedRows":31,"fields":list(WIDE_OUTPUT),"page":1,"pageSize":50,"serverSide":True}})
        if path == "/alerts/records":
            return route.fulfill(json={"content":[],"totalElements":0,"totalPages":0})

        if path == "/auth/users":
            return route.fulfill(json=[])
        if path == "/auth/audit":
            return route.fulfill(json={"rows":[],"total":0})
        if path == "/crawler/xml":
            return route.fulfill(body=FLOW_XML,content_type="application/xml")
        if path == "/crawler/editor/revision":
            return route.fulfill(json={"code":1,"data":{"revision":"fixture","xml":FLOW_XML}})
        if path == "/crawler/editor/draft":
            return route.fulfill(json={"code":1,"data":None})
        if path == "/crawler/shapes":
            return route.fulfill(json=SHAPES)
        if path in ("/crawler/grammers", "/datasource/all", "/templates"):
            return route.fulfill(json=[])
        if path in ENVELOPES:
            return route.fulfill(json={"code":1,"data":ENVELOPES[path]})
        return route.fulfill(json={"code":1,"data":[]})

    def visit(self, key):
        self.page.goto(BASE+"/app/"+key,wait_until="domcontentloaded")
        expect(self.page.locator(".cf-shell")).to_be_visible()
        expect(self.page.locator(".cf-main")).to_be_visible()
        self.page.wait_for_function("document.querySelector('.cf-main') && document.querySelector('.cf-main').textContent.trim().length > 0")
        expect(self.page.get_by_text("模块加载失败，请刷新重试。", exact=False)).to_have_count(0)

    def test_native_routes(self):
        for route, endpoint in ROUTES.items():
            with self.subTest(module=route):
                before=len(self.requests)
                count=len(self.errors)
                self.visit(route)
                # Asynchronous component loads and API requests must be observed.
                self.page.wait_for_function("document.querySelector('.cf-main') !== null")
                for _ in range(50):
                    if endpoint in self.requests[before:]:
                        break
                    self.page.wait_for_timeout(100)
                self.assertIn(endpoint,self.requests[before:],f"{route} did not request its API")
                self.assertEqual(self.errors[count:],[],f"{route}: uncaught JS errors")
                expect(self.page.get_by_text("完整原版工作台", exact=True)).to_have_count(0)
                shots=os.getenv("CRAWLER_SMOKE_DIR")
                if shots and route in ["dashboard","workflow","tasks","scheduler","executions"]:
                    out=Path(shots)
                    out.mkdir(parents=True,exist_ok=True)
                    self.page.screenshot(path=out/(route+".png"),full_page=False)
                if route == "dashboard":
                    expect(self.page.get_by_text("8,264",exact=True)).to_be_visible()
                    output=os.getenv("CRAWLER_SMOKE_SCREENSHOT")
                    if output:self.page.screenshot(path=output,full_page=True)

    def test_unified_old_urls(self):
        for old, new in [("legacy-index.html","dashboard"),("crawlerList.html","workflow"),("users.html","users"),("history.html","executions")]:
            self.page.goto(BASE+"/"+old,wait_until="domcontentloaded")
            self.page.wait_for_url("**/app/"+new)
            expect(self.page.locator(".cf-shell")).to_be_visible()
            expect(self.page.locator(".cf-main iframe")).to_have_count(0)
            expect(self.page.get_by_text("完整原版工作台",exact=True)).to_have_count(0)

    def test_dev_editor_redirect(self):
        # Verify the development server itself, not just the Vite closeBundle output.
        with socket.socket() as sock:
            sock.bind(("127.0.0.1", 0))
            port = sock.getsockname()[1]
        root = DIST.parent
        base = f"http://127.0.0.1:{port}"
        process = subprocess.Popen(["node", "node_modules/vite/bin/vite.js",
                                    "--host", "127.0.0.1", "--port", str(port), "--strictPort"],
                                   cwd=root, stdout=subprocess.DEVNULL, stderr=subprocess.STDOUT)
        try:
            deadline = time.monotonic() + 30
            while True:
                if process.poll() is not None or time.monotonic() > deadline:
                    self.fail("Vite dev server failed to start")
                try:
                    with urlopen(base + "/", timeout=1) as response:
                        if response.status == 200:
                            break
                except OSError:
                    time.sleep(.2)
            self.page.unroute("**/*")
            def dev_route(route):
                path = urlsplit(route.request.url).path
                if urlsplit(route.request.url).hostname != "127.0.0.1":
                    route.abort()
                elif path.split("/")[1] in {"auth", "crawler", "dashboard", "rest", "platform", "ai", "alerts", "selector-health", "templates", "api", "actuator", "export", "execution", "task", "datasource", "function", "job", "proxy", "data-center"}:
                    self.serve(route)
                else:
                    route.continue_()
            self.page.route("**/*", dev_route)
            self.page.goto(base + "/editor.html?id=demo-flow#preview", wait_until="domcontentloaded")
            self.page.wait_for_url("**/app/editor?id=demo-flow#preview", timeout=60000)
            expect(self.page.locator(".cf-shell")).to_be_visible(timeout=60000)
            child = self.page.frame_locator('iframe[title="完整流程编辑器"]')
            expect(child.locator(".gf-flow-node")).to_have_count(6, timeout=60000)
            self.assertEqual(self.errors, [])
        finally:
            process.terminate()
            try:
                process.wait(timeout=5)
            except subprocess.TimeoutExpired:
                process.kill()
                process.wait()

    def test_editor_legacy_and_return(self):
        self.page.goto(BASE+"/editor.html?id=demo-flow#preview",wait_until="domcontentloaded")
        self.page.wait_for_url("**/app/editor?id=demo-flow#preview")
        expect(self.page.locator(".cf-shell")).to_be_visible()
        frame=self.page.locator('iframe[title="完整流程编辑器"]')
        expect(frame).to_be_visible()
        child=self.page.frame_locator('iframe[title="完整流程编辑器"]')
        expect(child.locator(".editor-container")).to_be_visible()
        expect(child.locator(".gf-flow-node")).to_have_count(6)
        expect(self.page.get_by_role("button",name="检查流程结构")).to_be_enabled()
        self.page.get_by_role("button",name="检查流程结构").click()
        expect(self.page.get_by_text("当前画布：6 个节点",exact=False)).to_be_visible()
        self.page.get_by_role("button",name="关闭检查").click()
        self.page.get_by_role("button",name="适应画布").click()
        self.assertTrue((DIST/"editor.html").exists())
        expect(self.page.get_by_text("流程画布",exact=True)).to_be_visible()
        self.assertEqual(self.errors,[])
        shots=os.getenv("CRAWLER_SMOKE_DIR")
        if shots:
            out=Path(shots);out.mkdir(parents=True,exist_ok=True)
            self.page.screenshot(path=out/"editor.png",full_page=False)

    def test_workflow_confirmation(self):
        self.allow_run=True
        self.visit("workflow")
        expect(self.page.get_by_text(FLOW["name"],exact=True)).to_be_visible()
        self.page.get_by_role("button",name="运行",exact=True).click()
        expect(self.page.get_by_text("将正式运行",exact=False)).to_be_visible()
        self.page.get_by_role("button",name="取消",exact=True).click()
        self.assertEqual(self.posts,[])
        self.page.get_by_role("button",name="运行",exact=True).click()
        self.page.get_by_role("button",name="确认",exact=True).click()
        expect(self.page.get_by_text("查看本次运行结果",exact=True)).to_be_visible()
        self.assertEqual(self.posts,[("/crawler/run","id=demo-flow","1")])

    def test_workflow_creation_recent_and_share_link(self):
        self.visit("workflow")
        expect(self.page.get_by_text("创建：",exact=False)).to_contain_text("2026")
        self.page.get_by_role("button",name="最近结果",exact=True).click()
        dialog=self.page.get_by_role("dialog")
        expect(dialog.get_by_text("用户数据的_row字段",exact=True)).to_be_visible()
        expect(dialog.get_by_text("真实响应字段值-15",exact=True)).to_be_visible()
        self.assertGreaterEqual(self.output_loads,2,"First same-second snapshot must be retried")
        self.assertTrue(any(path=="/crawler/executions" and params.get("flowId")==["demo-flow"] and params.get("limit")==["1"] for path,params in self.request_queries))
        expect(dialog.get_by_text("部分保存 31 行",exact=True)).to_be_visible()
        dialog.get_by_role("button",name="质量报告",exact=True).click()
        expect(dialog.get_by_text("25.0%",exact=True)).to_be_visible()
        expect(dialog.get_by_text("高频实际值 ×3",exact=True)).to_be_visible()
        dialog.get_by_role("button",name="关闭",exact=True).filter(has_text="关闭").click()
        self.assertEqual(parse_qs(urlsplit(self.page.url).query).get("flowId"),["demo-flow"])
        self.page.goto(BASE+"/history.html?flowId=demo-flow&status=SUCCESS&from=2026-12-01#execution="+SHARE_ID,wait_until="domcontentloaded")
        expect(self.page.get_by_role("dialog").get_by_text("用户数据的_row字段",exact=True)).to_be_visible()
        self.assertTrue(any(path=="/crawler/executions" and params.get("status")==["SUCCESS"] and params.get("from")==["2026-12-01"] and params.get("flowId")==["demo-flow"] for path,params in self.request_queries))
        self.page.get_by_role("dialog").get_by_role("button",name="关闭",exact=True).filter(has_text="关闭").click()
        self.assertFalse(urlsplit(self.page.url).fragment)
        self.assertEqual(parse_qs(urlsplit(self.page.url).query).get("status"),["SUCCESS"])
        self.assertEqual(self.errors,[])

    def test_data_center_full_schema_preferences_and_scope(self):
        self.page.add_init_script("if(localStorage.getItem('gf-parity-init')===null){localStorage.setItem('gf-data-columns-demo-flow',JSON.stringify(['field_3']));localStorage.setItem('gf-parity-init','1')}")
        self.visit("data-center?flowId=demo-flow&executionId=demo-run")
        expect(self.page.get_by_text("全部数据集汇总",exact=True)).to_be_visible()
        expect(self.page.get_by_text("74",exact=True)).to_be_visible()
        expect(self.page.get_by_text("6.0 KB",exact=True)).to_be_visible()
        expect(self.page.get_by_role("columnheader",name="field_15",exact=True)).to_be_visible()
        expect(self.page.get_by_text("真实响应字段值-15",exact=True)).to_be_visible()
        expect(self.page.get_by_role("columnheader",name="field_3",exact=True)).to_have_count(0)
        self.page.get_by_role("button",name="重置列",exact=True).click()
        expect(self.page.get_by_role("columnheader",name="field_3",exact=True)).to_be_visible()
        self.page.reload(wait_until="domcontentloaded")
        expect(self.page.get_by_role("columnheader",name="field_3",exact=True)).to_be_visible()
        expect(self.page.get_by_role("columnheader",name="field_15",exact=True)).to_be_visible()
        self.assertTrue(any(path=="/crawler/data-center/rows" and params.get("executionId")==["demo-run"] for path,params in self.request_queries))
        self.assertEqual(self.errors,[])

    def test_dashboard_legacy_information(self):
        self.visit("dashboard")
        expect(self.page.get_by_text("旧凭据待更新",exact=False)).to_be_visible()
        expect(self.page.get_by_text("部分保存",exact=True)).to_be_visible()
        expect(self.page.get_by_text("已保存 31 行",exact=True)).to_be_visible()
        expect(self.page.get_by_role("region",name="近七日执行统计")).to_be_visible()
        self.assertEqual(self.errors,[])

    def test_mobile_shell(self):
        self.page.set_viewport_size({"width":390,"height":844})
        self.visit("dashboard")
        expect(self.page.get_by_text("8,264",exact=True)).to_be_visible()
        self.assertTrue(self.page.evaluate("document.documentElement.scrollWidth <= innerWidth+1"))
        self.page.get_by_role("button",name="切换菜单").click()
        expect(self.page.get_by_role("button",name="任务中心",exact=True)).to_be_visible()
        self.assertEqual(self.errors,[])

    def test_data_center_live_successful_batch_follow(self):
        # Exercise a full 120-second browser clock advance without calling real market endpoints.
        def batch(id,minute,status="SUCCESS",saved=10,trigger="CRON"):
            return {"id":id,"status":status,"startTime":"2026-12-31 13:"+minute+":00","savedRows":saved,"outputCount":10,"triggerType":trigger}
        old=batch("old","00")
        first=batch("first","02")
        second=batch("second","04")
        failed=batch("failed","06","FAILED",10)
        trial=batch("trial","07","SUCCESS",10,"TEST")
        empty=batch("empty","08","SUCCESS",0)
        self.live_batches=[first,old]
        self.live_bad_rows=False
        self.live_calls=[]
        def live_serve(route):
            url=urlsplit(route.request.url)
            if url.hostname!="127.0.0.1" or route.request.method!="GET":
                return self.serve(route)
            if url.path=="/crawler/data-center/executions":
                self.live_calls.append(("batches",None))
                return route.fulfill(json={"code":1,"data":self.live_batches})
            if url.path=="/crawler/data-center/rows":
                params=parse_qs(url.query)
                id=params.get("executionId",["all"])[0]
                self.live_calls.append(("rows",id))
                if self.live_bad_rows:
                    return route.fulfill(status=500,json={"code":0,"message":"离线模拟读取错误"})
                rows=[{"概念":"离线概念","采集时间":"2026-12-31 13:04:01","涨跌额(元)":"-0.50","行情状态":"收盘","热榜涨跌幅(%)":"—","股票名称":"离线样例-"+id,"现价(元)":"12.34","股票代码":"000001","排名变化":"2","热度值":"123456","涨跌幅(%)":"+1.25%","行情时间":"2026-12-31 13:04:00","热度排名":"1"}]
                return route.fulfill(json={"code":1,"data":{"rows":rows,"total":1,"savedRows":10,"fields":list(rows[0]),"page":1,"pageSize":50,"serverSide":True}})
            return self.serve(route)
        self.page.unroute("**/*")
        self.page.route("**/*",live_serve)
        self.page.clock.install()
        self.page.add_init_script("localStorage.setItem('gf-data-columns-demo-flow',JSON.stringify(['概念']))")
        self.visit("data-center?flowId=demo-flow&live=1")
        expect(self.page.get_by_text("离线样例-first",exact=True)).to_be_visible()
        table=self.page.locator(".cf-live-market-table")
        expect(table).to_be_visible()
        expected=["序号","热度排名","股票代码","股票名称","现价(元)","涨跌幅(%)","热度值","排名变化","行情时间","行情状态","采集时间","涨跌额(元)","热榜涨跌幅(%)","操作"]
        self.assertEqual(table.locator("thead th").all_inner_texts(),expected)
        sizes=table.locator("thead th").evaluate_all("els=>els.map(e=>e.getBoundingClientRect().width)")
        self.assertLessEqual(sum(sizes[:6]),650)
        self.assertGreaterEqual(min(sizes[1:6]),85)
        expect(table.get_by_text("000001",exact=True)).to_be_visible()
        self.assertEqual(table.get_by_text("+1.25%",exact=True).evaluate("e=>getComputedStyle(e).color"),"rgb(255, 130, 137)")
        self.assertEqual(table.get_by_text("-0.50",exact=True).evaluate("e=>getComputedStyle(e).color"),"rgb(102, 210, 163)")
        self.assertNotIn(table.get_by_text("—",exact=True).evaluate("e=>getComputedStyle(e).color"),["rgb(255, 130, 137)","rgb(102, 210, 163)"])
        self.assertEqual(table.get_by_text("000001",exact=True).evaluate("e=>getComputedStyle(e).whiteSpace"),"nowrap")
        expect(self.page.get_by_role("button",name="暂停实时刷新",exact=True)).to_be_visible()
        expect(self.page.get_by_text("上次成功刷新",exact=True)).to_be_visible()
        expect(self.page.get_by_text("当前成功批次开始时间",exact=True)).to_be_visible()
        self.assertNotIn(("rows","all"),self.live_calls)
        self.assertEqual(self.live_calls.count(("batches",None)),1)
        self.live_batches=[second,first,old]
        self.page.clock.fast_forward(120100)
        expect(self.page.get_by_text("离线样例-second",exact=True)).to_be_visible()
        expect(self.page.get_by_text("离线样例-first",exact=True)).to_have_count(0)
        self.assertEqual(self.live_calls.count(("batches",None)),2)
        self.live_batches=[empty,trial,failed,second,first,old]
        self.page.clock.fast_forward(120100)
        expect(self.page.get_by_text("最新正式运行：成功 · 2026-12-31 13:08:00 · 已存 0 行；当前显示最近已落库的成功批次。",exact=True)).to_be_visible()
        expect(self.page.get_by_text("离线样例-second",exact=True)).to_be_visible()
        self.assertFalse(any(id in ("empty","trial","failed") for _,id in self.live_calls))
        self.live_bad_rows=True
        self.page.clock.fast_forward(120100)
        expect(self.page.get_by_text("离线模拟读取错误；未替换上次有效数据。",exact=True)).to_be_visible()
        expect(self.page.get_by_text("离线样例-second",exact=True)).to_be_visible()
        self.live_bad_rows=False
        if self.page.locator(".cf-shell:not(.collapsed)").count():
            self.page.get_by_role("button",name="切换菜单",exact=True).click()
        self.page.set_viewport_size({"width":390,"height":844})
        self.assertTrue(self.page.evaluate("document.documentElement.scrollWidth<=innerWidth+1"))
        # Selecting an actual historical batch exits the live query, and timer is cancelled.
        picker=self.page.locator(".semi-select").filter(has_text="2026-12-31 13:04:00")
        picker.click()
        self.page.get_by_text("2026-12-31 13:00:00 · 成功 · 已存 10 行（输出 10 行）",exact=True).click()
        expect(self.page.get_by_text("离线样例-old",exact=True)).to_be_visible()
        expect(self.page.locator(".cf-live-market-table")).to_have_count(0)
        self.assertNotIn("live",parse_qs(urlsplit(self.page.url).query))
        self.assertEqual(parse_qs(urlsplit(self.page.url).query).get("executionId"),["old"])
        calls=len(self.live_calls)
        self.page.clock.fast_forward(240100)
        self.assertEqual(len(self.live_calls),calls)
        expect(self.page.get_by_role("button",name="实时监控",exact=True)).to_be_visible()
        self.assertEqual(self.errors,[])

    def test_role_and_auth(self):
        self.role="viewer"
        self.visit("users")
        expect(self.page.get_by_text("无访问权限",exact=True)).to_be_visible()
        self.role="guest"
        self.page.goto(BASE+"/app/dashboard",wait_until="domcontentloaded")
        self.page.wait_for_url("**/login.html")
        expect(self.page.locator("body")).to_be_visible()

if __name__ == "__main__":
    unittest.main(verbosity=2)
