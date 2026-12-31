"""Real browser + HTTP integration: no API fixtures or external crawling.

Run via ./crawler-flow-frontend/tests/e2e/run.sh only. API calls share the actual
browser context's session cookie and use the public Nginx origin, not the backend port.
"""
import json
import os
import re
import time
import unittest
import uuid
import xml.etree.ElementTree as ET
from urllib.parse import urlsplit
from playwright.sync_api import sync_playwright, expect

BASE = os.environ.get("E2E_BASE", "")
PASSWORD = os.environ.get("E2E_PASSWORD", "")
TAG = os.environ.get("E2E_RUN_ID", "")
DB_PASSWORD = os.environ.get("DB_PASSWORD", "")
MARK = "acceptance-" + uuid.uuid4().hex[:12]


def graph(value):
    """Exactly two safe node types: start and constant output. No network, scripts or files."""
    model = ET.Element("mxGraphModel")
    root = ET.SubElement(model, "root")
    outer = ET.SubElement(root, "mxCell", id="0")
    ET.SubElement(outer, "JsonProperty", {"as": "data"}).text = json.dumps(
        {"flowName": MARK, "threadCount": "1"})
    ET.SubElement(root, "mxCell", id="1", parent="0")
    for idx, shape, props in [("2", "start", {}), ("3", "output",
            {"output-name": ["marker"], "output-value": [value]})]:
        cell = ET.SubElement(root, "mxCell", id=idx, style=shape, value=shape, parent="1", vertex="1")
        ET.SubElement(cell, "mxGeometry", {"as": "geometry", "x": str(int(idx)*80),
                                          "y": "80", "width": "24", "height": "24"})
        ET.SubElement(cell, "JsonProperty", {"as": "data"}).text = json.dumps({"shape": shape, **props})
    edge = ET.SubElement(root, "mxCell", id="4", parent="1", edge="1", source="2", target="3")
    ET.SubElement(edge, "mxGeometry", {"as": "geometry", "relative": "1"})
    return ET.tostring(model, encoding="unicode")


def wide_graph(name, marker, last_value):
    """Two safe nodes; all 16 columns are produced by the real execution engine."""
    root = ET.fromstring(graph(marker))
    flow = root.find("./root/mxCell[@id='0']/JsonProperty")
    flow.text = json.dumps({"flowName": name, "threadCount": "1"})
    output = root.find("./root/mxCell[@id='3']/JsonProperty")
    names = ["marker"] + [f"field_{i:02d}" for i in range(1, 16)]
    values = [marker] + [str(i) for i in range(1, 15)] + [str(last_value)]
    output.text = json.dumps({"shape": "output", "output-name": names, "output-value": values})
    return ET.tostring(root, encoding="unicode")


class LiveAcceptance(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        # Defensive guard, independent of the orchestration script.
        if not re.fullmatch(r"cfe2e-[0-9a-f]{12}", TAG) or not re.fullmatch(
                r"http://127\.0\.0\.1:[0-9]+", BASE) or not PASSWORD or not DB_PASSWORD:
            raise RuntimeError("Use the isolated E2E run.sh; refusing an arbitrary installation")
        cls.pw = sync_playwright().start()
        cls.browser = cls.pw.chromium.launch(executable_path=os.getenv("PLAYWRIGHT_EXECUTABLE_PATH"),
                                             args=["--no-sandbox", "--disable-dev-shm-usage"])

    @classmethod
    def tearDownClass(cls):
        cls.browser.close()
        cls.pw.stop()

    def context(self):
        ctx = self.browser.new_context(viewport={"width":1440, "height":900}, service_workers="block")
        self.addCleanup(ctx.close)
        origin = urlsplit(BASE).netloc
        # No mocked responses. Block any unexpected external browser fetch.
        ctx.route("**/*", lambda route: route.continue_()
                  if urlsplit(route.request.url).netloc == origin else route.abort())
        return ctx

    def call(self, ctx, path, method="GET", status=200, params=None, body=None, form=None, unwrap=True):
        args = {"method": method, "headers": {"Origin": BASE, "X-Crawler-CSRF": "1"},
                "timeout": 15000}
        if params is not None:
            args["params"] = params
        if body is not None:
            args["data"] = body
        if form is not None:
            args["form"] = form
        res = ctx.request.fetch(BASE + path, **args)
        self.assertEqual(res.status, status, f"{method} {path}: {res.status} {res.text()[:500]}")
        if status != 200:
            return res
        text = res.text()
        if not text:
            return None
        try:
            payload = json.loads(text)
        except json.JSONDecodeError:
            return text
        if unwrap and isinstance(payload, dict) and "code" in payload:
            self.assertEqual(payload["code"], 1, f"{path}: {payload}")
            return payload.get("data")
        return payload

    def login_ui(self, ctx, username, password):
        page = ctx.new_page()
        page.goto(BASE + "/")
        page.wait_for_url("**/login.html")
        page.locator("#username").fill(username)
        page.locator("#password").fill(password)
        with page.expect_response(lambda r: r.url.endswith("/auth/login")) as login:
            page.locator("#btn").click()
        self.assertEqual(login.value.status, 200)
        expect(page.locator(".cf-shell")).to_be_visible(timeout=20000)
        self.assertEqual(self.call(ctx, "/auth/me")["username"], username)
        return page

    def visit(self, page, route, api_path, query=""):
        with page.expect_response(lambda r: urlsplit(r.url).path == api_path and r.status == 200,
                                  timeout=20000):
            page.goto(BASE + "/app/" + route + query, wait_until="domcontentloaded")
        expect(page.locator(".cf-shell")).to_be_visible()
        expect(page.locator(".cf-main")).to_be_visible()
        expect(page.get_by_text("模块加载失败，请刷新重试。", exact=False)).to_have_count(0)
        expect(page.get_by_text("完整原版工作台", exact=True)).to_have_count(0)
        if route != "editor":
            expect(page.locator(".cf-main iframe")).to_have_count(0)
        print(f"[PASS] browser route {route} received {api_path}")

    def test_workflow_lifecycle(self):
        admin = self.context()
        self.call(admin, "/crawler/list", status=401)
        self.call(admin, "/auth/login", method="POST", status=400,
                  body={"username":"admin","password":"not-the-password"})
        page = self.login_ui(admin, "admin", PASSWORD)
        self.assertEqual(self.call(admin, "/auth/me")["role"], "admin")
        viewer = self.context()
        self.call(admin, "/auth/users", method="POST",
                  body={"username":MARK, "password":PASSWORD, "role":"viewer"})
        viewer_page = self.login_ui(viewer, MARK, PASSWORD)
        self.assertEqual(self.call(viewer, "/auth/me")["role"], "viewer")
        self.call(viewer, "/auth/users", status=403)
        expect(viewer_page.locator("nav").get_by_text("用户管理", exact=True)).to_have_count(0)
        page.goto(BASE+"/legacy-index.html")
        page.wait_for_url("**/app/dashboard")
        print("[PASS] browser login, unified route redirect and role restrictions")
        created = self.call(admin, "/crawler/editor/save", method="POST",
                            body={"name":MARK,"xml":graph("before"),"revision":""})
        flow = created["id"]
        self.assertFalse(created["conflict"])
        self.call(viewer, "/crawler/run", method="POST", params={"id":flow}, status=403)
        original = self.call(admin, "/crawler/editor/revision", params={"id":flow})
        edited = self.call(admin, "/crawler/editor/save", method="POST",
                           body={"id":flow,"name":MARK,"xml":graph(MARK),"revision":original["revision"]})
        self.assertFalse(edited["conflict"])
        stale = self.call(admin, "/crawler/editor/save", method="POST",
                          body={"id":flow,"name":MARK,"xml":graph("stale"),"revision":original["revision"]})
        self.assertTrue(stale["conflict"])
        self.assertIn(MARK, self.call(admin, "/crawler/xml", params={"id":flow}))
        self.visit(page, "workflow", "/crawler/list")
        expect(page.locator(".cf-main").get_by_text(MARK, exact=True).first).to_be_visible(timeout=20000)
        versions = self.call(admin, "/crawler/versions", params={"id":flow})
        self.assertGreaterEqual(len(versions), 2)
        self.call(admin, "/crawler/version/diff", params={"id":flow,"from":versions[-1]["versionNo"]})
        self.call(admin, "/crawler/version/rollback", method="POST",
                  params={"id":flow,"version":versions[-1]["versionNo"]})
        self.assertIn("before", self.call(admin, "/crawler/xml", params={"id":flow}))
        self.call(admin, "/crawler/version/rollback", method="POST",
                  params={"id":flow,"version":versions[0]["versionNo"]})
        self.assertIn(MARK, self.call(admin, "/crawler/xml", params={"id":flow}))
        self.visit(page, "versions", "/crawler/versions", "?id="+flow)
        expect(page.get_by_role("button", name="与当前对比").first).to_be_visible()
        with page.expect_response(lambda r: "/crawler/version/diff" in r.url and r.status==200):
            page.get_by_role("button", name="与当前对比").first.click()
        self.visit(page, "editor", "/crawler/xml", "?id="+flow)
        expect(page.frame_locator('iframe[title="完整流程编辑器"]').locator(".gf-flow-node")).to_have_count(2)
        self.visit(page, "editCron", "/crawler/workspace/schedule-policy", "?id="+flow+"&cron=0%200%209%20*%20*%20%3F")
        print("[PASS] flow creation/edit, revision conflict, version diff/rollback and real UI list")
        templates = self.call(admin, "/templates")
        self.assertTrue(templates)
        file = templates[0]["file"]
        self.call(admin, "/templates/preview", params={"file":file})
        imported = self.call(admin, "/templates/import", method="POST", params={"file":file})["id"]
        self.assertEqual(str(self.call(admin, "/crawler/get", params={"id":imported})["enabled"]), "0")
        # Never schedule/run a catalog or seeded flow.
        self.call(admin, "/crawler/remove", method="POST", params={"id":imported})
        self.visit(page, "templates", "/templates")
        print("[PASS] template preview/import stopped; archived without executing")
        self.call(admin, "/crawler/cron", method="POST", params={"id":flow,"cron":"0 0 3 * * ?"})
        self.call(admin, "/crawler/workspace/schedule-policy", method="POST", params={"id":flow},
                  body={"timezone":"Asia/Shanghai","weekdays":"1,2,3,4,5,6,7","misfirePolicy":"skip"})
        policy = self.call(admin, "/crawler/workspace/schedule-policy", params={"id":flow})
        self.assertEqual(policy["timezone"], "Asia/Shanghai")
        self.assertTrue(policy["nextTimes"])
        # Scheduler execution stays disabled globally; only the harmless generated flow's
        # enable/disable state is verified, never an imported or seeded flow.
        self.call(admin, "/crawler/start", method="POST", params={"id":flow})
        self.assertEqual(str(self.call(admin, "/crawler/get", params={"id":flow})["enabled"]), "1")
        self.call(admin, "/crawler/stop", method="POST", params={"id":flow})
        self.assertEqual(str(self.call(admin, "/crawler/get", params={"id":flow})["enabled"]), "0")
        self.visit(page, "scheduler", "/crawler/workspace/calendar")
        # Execute through the real user's React list, not directly via an API.
        self.visit(page, "workflow", "/crawler/list")
        page.get_by_role("row").filter(has_text=MARK).get_by_role("button", name="运行", exact=True).click()
        with page.expect_response(lambda r: urlsplit(r.url).path == "/crawler/run" and
                                  r.request.method == "POST") as run:
            page.get_by_role("button", name="确认", exact=True).click()
        self.assertEqual(run.value.status, 200)
        task_body = run.value.json()
        self.assertEqual(task_body["code"], 1, task_body)
        task = task_body["data"]
        execution = task["executionId"]
        self.assertIn(task["state"], ("QUEUED","RUNNING","SUCCESS"))
        deadline = time.monotonic()+60
        while True:
            record = self.call(admin, "/crawler/executions/"+execution)
            if record["status"] not in ("QUEUED","RUNNING","PAUSED"):
                break
            self.assertLess(time.monotonic(), deadline, "execution timed out")
            time.sleep(.5)
        self.assertEqual(record["status"], "SUCCESS", record)
        self.assertGreaterEqual(record["outputCount"], 1)
        history = self.call(admin, "/crawler/executions", params={"flowId":flow,"page":1,"limit":20})
        self.assertIn(execution,[r["id"] for r in history["content"]])
        rows = self.call(admin, "/crawler/data-center/rows", params={"flowId":flow,"executionId":execution})
        self.assertIn({"marker":MARK}, rows["rows"])
        self.assertIn(MARK, self.call(admin, "/crawler/executions/"+execution+"/outputs.csv"))
        self.visit(page, "tasks", "/crawler/executions/tasks")
        self.visit(page, "executions", "/crawler/executions")
        self.visit(page, "executions", "/crawler/executions/"+execution, "?executionId="+execution)
        expect(page.get_by_text(MARK,exact=False).first).to_be_visible()
        self.visit(page, "data-center", "/crawler/data-center/datasets", "?flowId="+flow)
        expect(page.get_by_text(MARK,exact=True).first).to_be_visible()
        print("[PASS] schedule preview, queue submission, real execution/output/history/data center and CSV")
        source = self.call(admin, "/datasource/save", method="POST", form={
            "name":MARK,"driverClassName":"com.mysql.cj.jdbc.Driver","jdbcUrl":
            "jdbc:mysql://mysql:3306/crawlerflow?allowPublicKeyRetrieval=true&useSSL=false",
            "username":"root","password":DB_PASSWORD})
        self.call(admin, "/datasource/test-saved", method="POST", params={"id":source})
        stored = self.call(admin, "/datasource/get", params={"id":source})
        self.assertEqual(stored["name"], MARK)
        self.assertFalse(stored.get("password"))
        self.visit(page, "datasource", "/datasource/all")
        self.visit(page, "datasource-edit", "/datasource/get", "?id="+source)
        self.visit(page, "datasource-schema", "/datasource/usage", "?id="+source)
        self.call(admin, "/datasource/remove", method="POST", params={"id":source})
        rule = self.call(admin, "/alerts/rules/save", method="POST", form={
            "name":MARK,"flowId":flow,"type":"CONSECUTIVE_FAILURES","threshold":"1",
            "windowMinutes":"5","minSamples":"1","cooldownMinutes":"5","enabled":"0"})
        self.assertIn(rule["id"],[r["id"] for r in self.call(admin,"/alerts/rules")])
        self.visit(page, "alerts", "/alerts/summary")
        self.call(admin, "/alerts/rules/remove", method="POST", params={"id":rule["id"]})
        print("[PASS] real MySQL datasource connectivity/masking and disabled alert rule lifecycle")
        self.call(admin, "/crawler/remove", method="POST", params={"id":flow})
        self.assertIn(flow,[r["id"] for r in self.call(admin,"/crawler/workspace/trash")])
        self.visit(page, "trash", "/crawler/workspace/trash")
        self.call(admin, "/crawler/workspace/restore", method="POST", params={"id":flow})
        self.assertEqual(self.call(admin, "/crawler/get", params={"id":flow})["name"], MARK)
        self.call(admin, "/crawler/remove", method="POST", params={"id":flow})
        for route, api_path in [
            ("dashboard","/dashboard/stats"),("mobile","/crawler/list"),("monitor","/crawler/workspace/monitor"),
            ("users","/auth/users"),("audit","/auth/audit"),("security","/crawler/credentials"),
            ("ai","/ai/config"),("functions","/crawler/grammers"),("market","/platform/market"),
            ("platform","/platform/usage"),("selector-health","/selector-health/summary"),
        ]:
            self.visit(page,route,api_path)
        self.call(admin, "/auth/users/password", method="POST",
                  body={"username":MARK,"password":PASSWORD+"-reset"})
        self.call(viewer, "/auth/me", status=401)
        self.call(admin, "/auth/logout", method="POST")
        self.call(admin, "/auth/me", status=401)
        print("[PASS] archive/restore, session revocation and logout")

    def wait_execution(self, ctx, execution):
        deadline = time.monotonic() + 60
        while True:
            row = self.call(ctx, "/crawler/executions/" + execution)
            if row["status"] not in ("QUEUED", "RUNNING", "PAUSED"):
                self.assertEqual(row["status"], "SUCCESS", row)
                return row
            self.assertLess(time.monotonic(), deadline, "execution timed out")
            time.sleep(.3)

    def test_complete_data_lifecycle(self):
        # A second fresh workflow produces wide rows in two distinct real execution batches.
        # No seeded flows, external fetching or fabricated API fixtures.
        admin = self.context()
        page = self.login_ui(admin, "admin", PASSWORD)
        name = MARK + "-wide"
        marker = name + "-row"
        before_xml = wide_graph(name, marker, 100)
        created = self.call(admin, "/crawler/editor/save", method="POST",
                            body={"name": name, "xml": before_xml, "revision": ""})
        flow = created["id"]
        self.assertFalse(created["conflict"])
        exe = self.call(admin, "/crawler/run", method="POST", params={"id": flow})["executionId"]
        self.assertEqual(self.wait_execution(admin, exe)["outputCount"], 1)
        rev = self.call(admin, "/crawler/editor/revision", params={"id": flow})["revision"]
        saved = self.call(admin, "/crawler/editor/save", method="POST",
                          body={"id": flow, "name": name, "xml": wide_graph(name, marker, 200), "revision": rev})
        self.assertFalse(saved["conflict"])
        second = self.call(admin, "/crawler/run", method="POST", params={"id": flow})["executionId"]
        self.assertNotEqual(exe, second)
        record = self.wait_execution(admin, second)
        self.assertEqual(record["outputCount"], 1)
        self.assertEqual(record["savedCount"], 1)
        fields = {"marker"} | {f"field_{i:02d}" for i in range(1, 16)}
        for execution, last in [(exe, "100"), (second, "200")]:
            data = self.call(admin, "/crawler/data-center/rows", params={"flowId": flow, "executionId": execution})
            self.assertEqual(data["total"], 1)
            self.assertEqual(set(data["fields"]), fields)
            self.assertEqual(set(data["rows"][0]), fields)
            self.assertEqual(data["rows"][0]["marker"], marker)
            self.assertEqual(str(data["rows"][0]["field_15"]), last)
        ds = next(x for x in self.call(admin, "/crawler/data-center/datasets") if x["id"] == flow)
        self.assertEqual(ds["savedRows"], 2)
        self.assertEqual(ds["batches"], 2)
        self.assertGreater(ds["dataBytes"], 0)
        self.visit(page, "data-center", "/crawler/data-center/datasets", "?flowId="+flow+"&executionId="+second)
        expect(page.get_by_role("columnheader", name="field_15", exact=False).first).to_be_visible(timeout=20000)
        expect(page.get_by_text(marker, exact=True).first).to_be_visible()
        # Batch comparison must return the precise field change, not just a success banner.
        diff = self.call(admin, "/crawler/data-center/compare",
                         params={"flowId":flow,"before":exe,"after":second,"key":"marker"})
        self.assertEqual(diff["changedTotal"], 1)
        self.assertEqual(diff["addedTotal"], 0)
        self.assertEqual(diff["removedTotal"], 0)
        self.assertEqual(diff["unchanged"], 0)
        self.assertIn("field_15", json.dumps(diff["changed"]))
        self.assertIn("100", json.dumps(diff["changed"]))
        self.assertIn("200", json.dumps(diff["changed"]))
        rule = {"flowId":flow,"executionId":second,"required":"marker","numeric":"field_15","min":1,
                "rangeField":"field_15","minValue":0,"maxValue":1000,"action":"report"}
        good = self.call(admin, "/crawler/data-center/validate", method="POST", body=rule)
        self.assertTrue(good["passed"])
        self.assertEqual(good["savedRows"], 1)
        bad = self.call(admin, "/crawler/data-center/validate", method="POST", body={**rule,"min":2})
        self.assertFalse(bad["passed"])
        self.assertTrue(bad["issues"])
        # Real filtered asynchronous export and signed download.
        task = self.call(admin, "/crawler/export-tasks", method="POST",
                         body={"flowId":flow,"executionId":second,"format":"csv","columns":["marker","field_15"],"q":marker})
        deadline = time.monotonic() + 60
        while task["status"] not in ("DONE","FAILED"):
            self.assertLess(time.monotonic(), deadline, "export timed out")
            time.sleep(.3)
            task = self.call(admin, "/crawler/export-tasks/"+task["id"])
        self.assertEqual(task["status"], "DONE")
        self.assertEqual(task["rowCount"], 1)
        csv = self.call(admin, task["downloadUrl"])
        self.assertIn(marker,csv)
        self.assertIn("field_15",csv)
        self.assertIn("200",csv)
        self.assertNotIn("field_01",csv)
        # Safe trial results must remain isolated until explicit promotion.
        trial = self.call(admin, "/crawler/run-params", method="POST",
                          body={"id":flow,"params":{},"limit":1,"trial":True,"async":False})
        trial_id = trial["trialId"]
        temp = self.call(admin, "/crawler/trials/"+trial_id+"/preview")
        self.assertTrue(temp)
        self.assertIn(marker,json.dumps(temp))
        pre = self.call(admin, "/crawler/data-center/rows", params={"flowId":flow})
        self.assertEqual(pre["total"], 2)
        promoted = self.call(admin, "/crawler/trials/promote", method="POST", params={"trialId":trial_id})
        self.assertEqual(promoted["status"], "FORMAL")
        after = self.call(admin, "/crawler/data-center/rows", params={"flowId":flow})
        self.assertEqual(after["total"], 3)
        self.assertEqual(set(after["fields"]),fields)
        self.assertEqual(sum(r["marker"]==marker for r in after["rows"]),3)
        print("[PASS] multi-batch 16-column persistence and UI, comparison, quality, scoped CSV export, isolated trial & promotion")
        self.call(admin, "/crawler/remove", method="POST", params={"id":flow})

    def test_admin_data_visibility(self):
        admin = self.context()
        page = self.login_ui(admin, "admin", PASSWORD)
        # Isolated expired credential, no real secrets or connectivity probes.
        name = MARK+"-credential"
        secret = "synthetic-e2e-cookie="+uuid.uuid4().hex
        credential = self.call(admin, "/crawler/credentials/save", method="POST", body={
            "name":name,"type":"cookie","domain":"example.invalid","secret":secret,
            "expiresAt":"2000-01-01 00:00:00","enabled":"1"})
        cid = credential["id"]
        credentials = self.call(admin, "/crawler/credentials")
        row = next(x for x in credentials["items"] if x["id"]==cid)
        self.assertEqual(row["name"],name)
        self.assertFalse(secret in json.dumps(row), "credential plaintext must not be returned")
        expiry = self.call(admin, "/crawler/credentials/expiry")
        self.assertIn(cid,[x["id"] for x in expiry["items"]])
        self.assertGreaterEqual(expiry["expiredCount"],1)
        self.visit(page, "security", "/crawler/credentials")
        expect(page.locator(".cf-main").get_by_text(name,exact=True).first).to_be_visible()
        self.visit(page, "dashboard", "/dashboard/stats")
        expect(page.locator(".cf-main").get_by_text(name,exact=False).first).to_be_visible(timeout=20000)
        self.call(admin, "/crawler/credentials/enable", method="POST", params={"id":cid,"enabled":"0"})
        expiry = self.call(admin, "/crawler/credentials/expiry")
        self.assertNotIn(cid,[x["id"] for x in expiry["items"]])
        self.call(admin, "/crawler/credentials/remove", method="POST", params={"id":cid})
        # A real tenant and isolated Worker registration/heartbeat; no remote Worker call.
        tenant_code = MARK+"-tenant"
        tenant = self.call(admin, "/platform/tenants", method="POST", body={"code":tenant_code,"name":tenant_code})
        self.assertEqual(tenant["enabled"],"1")
        self.call(admin, "/platform/tenants/quota", method="POST", body={"code":tenant_code,"monthlyQuotaCny":42})
        tenants = self.call(admin, "/platform/tenants")
        actual = next(x for x in tenants if x["code"]==tenant_code)
        self.assertEqual(float(actual["monthlyQuotaCny"]),42)
        worker = self.call(admin, "/platform/workers/register", method="POST",
                           body={"name":MARK+"-worker","endpoint":"","capabilities":["http","render"]})
        self.call(admin, "/platform/workers/"+worker["id"]+"/heartbeat",method="POST",body={"loadPct":37})
        workers = self.call(admin, "/platform/workers")
        actual_worker = next(x for x in workers if x["id"]==worker["id"])
        self.assertEqual(actual_worker["loadPct"],37)
        self.assertEqual(actual_worker["status"],"ONLINE")
        self.assertIn("render",actual_worker["capabilities"])
        self.assertIsNotNone(actual_worker["heartbeatAgeSeconds"])
        self.visit(page, "platform", "/platform/usage")
        # Real API-key lifecycle: the plaintext is never returned by list and the key is disabled.
        api_key = self.call(admin, "/crawler/api-keys", method="POST", body={"name":MARK+"-key","rateLimitPerMin":30})
        self.assertTrue(bool(api_key["apiKey"]))
        api_keys = self.call(admin, "/crawler/api-keys")
        saved_key = next(x for x in api_keys if x["id"]==api_key["id"])
        self.assertFalse("apiKey" in saved_key)
        self.assertEqual(saved_key["rateLimitPerMin"],30)
        self.call(admin, "/crawler/api-keys/"+api_key["id"]+"/disable", method="POST")
        api_keys = self.call(admin, "/crawler/api-keys")
        self.assertFalse(next(x for x in api_keys if x["id"]==api_key["id"])["enabled"])
        # Explicitly use local rule-based generation; draft is not run and never calls an LLM.
        self.call(admin, "/ai/config/save", method="POST", body={"provider":"local"})
        cfg = self.call(admin, "/ai/config")
        self.assertEqual(cfg["provider"],"local")
        self.assertEqual(cfg["mode"],"local")
        draft = self.call(admin, "/ai/generate-flow", method="POST",
                          body={"description":"从 https://example.invalid/books 采集图书标题和价格"})
        self.assertTrue(draft["flowName"])
        self.assertTrue(draft["nodes"])
        self.assertIn("mxGraphModel",draft["xml"])
        self.visit(page, "ai", "/ai/config")
        print("[PASS] masked credential expiry visibility, tenant/worker data, API-key lifecycle and local AI draft")


if __name__ == "__main__":
    unittest.main(verbosity=2)
