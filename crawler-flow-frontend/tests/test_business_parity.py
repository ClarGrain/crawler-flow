"""Nonempty real-API-contract fixtures for data and interaction parity.
No network writes: all mutation responses are intercepted in a test browser.
"""
import json
import unittest
from urllib.parse import urlsplit, parse_qs
from playwright.sync_api import expect
import test_react_smoke as smoke


def env(data):
    return {"code": 1, "data": data}


class BusinessParity(smoke.ReactSmoke):
    def setUp(self):
        super().setUp()
        self.native_dialogs=[]
        self.page.on("dialog", lambda d: (self.native_dialogs.append(d.message),d.dismiss()))
        self.addCleanup(lambda: self.assertEqual(self.native_dialogs,[]))
        self.posts = []
        self.market = {"id":"market-flow","name":"完整流程模板","type":"flow","author":"模板作者甲",
                       "tenantId":"default","visibility":"public","version":"2.0","downloads":17}
        self.record = {"id":"alert-example","ruleId":"rule-1","ruleName":"告警指标","flowId":"demo-flow",
                       "flowName":"现有流程","level":"WARN","message":"样本阈值异常","status":"OPEN",
                       "notified":"0","createDate":"2026-12-31 09:20:00"}
        self.rule = {"id":"rule-1","name":"告警指标","flowId":"demo-flow","type":"FAILURE_RATE",
                     "threshold":0.5,"minSamples":7,"windowMinutes":60,"cooldownMinutes":30,
                     "enabled":"1"}
        self.cred = {"id":"cred-1","name":"旧凭据","enabled":"0","type":"cookie","domain":"example.invalid",
                     "masked":"*******","expiryStatus":"expiring","daysLeft":3,"probeFailCount":2,
                     "probeFailThreshold":4,"lastProbeStatus":"dead","lastProbeAt":"2026-12-31 08:20:00",
                     "expiresAt":"2027-01-03 08:20:00","allowedFlows":""}
        self.paths = {
            "/ai/config":env({"enabled":True,"provider":"openai-compatible","baseUrl":"https://example.invalid",
                              "model":"test-model","hasApiKey":False,"mode":"local","cryptoKeyConfigured":False}),
            "/platform/tenants":env([{"id":"tenant-1","code":"default","name":"默认租户甲","enabled":"1","monthlyQuotaCny":0},
                                      {"id":"tenant-2","code":"disabled","name":"停用租户甲","enabled":"0","monthlyQuotaCny":12}]),
            "/platform/workers":env([{"id":"worker-1","name":"节点甲","status":"ONLINE","capabilities":"render,parse",
                                       "endpoint":"https://example.invalid","loadPct":42,"heartbeatAgeSeconds":9}]),
            "/platform/usage":env([{"tenantId":"default","month":"2026-12","executions":2,"estimatedCostCny":0.1234}]),
            "/platform/market":env([self.market]),
            "/crawler/other":[{"id":"demo-flow","name":"现有流程"}],
            "/crawler/credentials":env({"keyConfigured":True,"warnDays":7,"items":[self.cred]}),
            "/crawler/rate-limits":env([{"id":"rl","domain":"limit.invalid","enabled":"0","effectiveIntervalMs":1234}]),
            "/crawler/proxies/health":env([{"id":"proxy","display":"proxy.invalid:8080","enabled":"1","health":"down",
                                            "healthMessage":"代理握手失败详情"}]),
            "/crawler/api-keys":env([{"id":"readkey","name":"只读密钥甲","enabled":True,"lastUsedDate":"2026-12-30 08:45:00"}]),
            "/alerts/rules":env([self.rule]),"/alerts/records":{"content":[self.record],"totalElements":1},
            "/alerts/summary":env({"openCount":1,"todayCount":1,"latest":[self.record]}),
            "/alerts/routing":env({"members":["负责人甲"],"routes":[]}),
            "/alerts/records/owners":env([{"alert_id":"alert-example","assignee":"负责人甲","assigned_at":"2026-12-31 09:23:00"}]),
            "/crawler/versions":[{"id":"v1","name":"历史流程","versionNo":1,"cron":"0 0 11 * * ?","remark":"已保存","xmlLength":1234}],
            "/crawler/version/diff":{"nodesFrom":6,"nodesTo":6,"edgesFrom":5,"edgesTo":5,"linesAdded":1,"linesRemoved":1,
                                       "sizeFrom":1234,"sizeTo":2345,"shapesFrom":{"start":1},"shapesTo":{"start":1}},
            "/crawler/version":{"xml":smoke.FLOW_XML},
            "/crawler/grammers":env([{"function":"string","owner":"com.example.StringFunctions","method":"trim",
                                       "comment":"清理空格","example":"string.trim(v)","returns":["String"]}]),
            "/crawler/data-center/datasets":env([{"id":"demo-flow","name":"数据集甲"}]),
            "/datasource/usage":env({"usageCount":2,"health":{"status":"OK","checkedAt":1798678800000,"automatic":"1","checkMinutes":15}}),
            "/datasource/schema/tables":env([{"name":"table_one","type":"TABLE"},{"name":"table_two","type":"VIEW"}]),
        }

    def serve(self, route):
        path = urlsplit(route.request.url).path
        params = parse_qs(urlsplit(route.request.url).query)
        if route.request.method == "POST":
            self.posts.append((path, route.request.post_data))
            responses = {
                "/ai/generate-flow":env({"flowName":"后端真实生成名称","xml":smoke.FLOW_XML,"cronSuggestion":"0 0 7 * * ?",
                                          "nodes":[{"shape":"start","label":"开始"}]}),
                "/ai/test-connection":env({"mode":"llm","ok":False,"message":"连接请求超时"}),
                "/ai/cleaning-advice":env({"suggestions":[{"field":"price","issue":"货币符号","operation":"trim","reason":"价格需要规范","confidence":0.9}],"operationsText":"trim"}),
                "/ai/diagnose":env({"label":"限流","category":"BLOCKED","cause":"可能遭遇限流","steps":["检查访问授权","降低请求速率"],"confidence":0.8}),
                "/crawler/credentials/probe":env({"lastProbeStatus":"dead","probeDetail":"服务器拒绝登录态"}),
                "/platform/market/market-flow/install":env({**self.market,"content":json.dumps({"name":"流程下载甲","xml":smoke.FLOW_XML})}),
                "/crawler/import/preview":env({"supported":True,"cronValid":True,"name":"流程下载甲","warnings":[]}),
                "/crawler/import":"installed-flow",
            }
            if path in responses:
                val=responses[path]
                return route.fulfill(body=val,content_type="text/plain") if isinstance(val,str) else route.fulfill(json=val)
        if route.request.method=="GET":
            if path=="/datasource/schema/columns":
                return route.fulfill(json=env([{"name":"unique_old_field","type":"VARCHAR","size":255,"nullable":True}]))
            if path=="/crawler/list" and "/app/mobile" in self.page.url:
                page=int(params.get("page",["1"])[0])
                content=[{"id":f"page-{page}","name":f"流程第{page}页","enabled":"1","cron":"0 0 8 * * ?"}]
                return route.fulfill(json={"content":content,"totalElements":51,"totalPages":2})
            if path in self.paths:
                self.requests.append(path)
                return route.fulfill(json=self.paths[path])
        return super().serve(route)

    def test_business_ai_contract(self):
        self.visit("ai")
        expect(self.page.get_by_text("本地规则模式",exact=True)).to_be_visible()
        expect(self.page.get_by_text("未配置：本地规则模式无需填写",exact=True)).to_be_visible()
        self.page.get_by_role("button",name="测试连接",exact=True).click()
        self.page.locator(".cf-operation-dialog").get_by_role("button",name="确定",exact=True).click()
        expect(self.page.get_by_text("连接请求超时",exact=True).first).to_be_visible()
        self.page.get_by_label("描述目标、采集字段与策略").fill("每天早上采集样本")
        self.page.get_by_role("button",name="生成流程",exact=True).last.click()
        expect(self.page.get_by_label("流程名称")).to_have_value("后端真实生成名称")
        expect(self.page.get_by_text("0 0 7 * * ?",exact=True)).to_be_visible()
        self.page.get_by_role("button",name="清洗建议",exact=True).click()
        self.page.get_by_role("button",name="生成清洗建议",exact=True).click()
        expect(self.page.get_by_text("价格需要规范",exact=True)).to_be_visible()
        self.page.get_by_role("button",name="失败诊断",exact=True).click()
        self.page.get_by_label("错误信息",exact=True).fill("限流错误")
        self.page.get_by_role("button",name="开始诊断").click()
        expect(self.page.get_by_text("降低请求速率",exact=True)).to_be_visible()
        self.assertEqual(self.errors,[])

    def test_business_platform_contract(self):
        self.visit("platform")
        expect(self.page.get_by_text("默认租户甲",exact=True)).to_be_visible()
        expect(self.page.get_by_role("row").filter(has_text="默认租户甲").get_by_text("已启用",exact=True)).to_be_visible()
        expect(self.page.get_by_role("row").filter(has_text="停用租户甲").get_by_text("已停用",exact=True)).to_be_visible()
        expect(self.page.get_by_text("在线 1 / 共 1 个节点")).to_be_visible()
        expect(self.page.get_by_text("¥ 0.1234",exact=True)).to_be_visible()
        self.page.get_by_role("button",name="Worker 与派发").click()
        expect(self.page.get_by_text("render,parse",exact=True)).to_be_visible()
        expect(self.page.get_by_text("距心跳（秒）",exact=True)).to_be_visible()
        self.assertEqual(self.errors,[])

    def test_business_market_preview_and_import_contract(self):
        self.visit("market")
        expect(self.page.get_by_text("作者 模板作者甲",exact=False)).to_be_visible()
        self.page.get_by_role("button",name="获取 / 安装").click()
        self.page.locator(".cf-operation-dialog").get_by_role("button",name="确定",exact=True).click()
        expect(self.page.get_by_text("该条目包含完整流程 XML",exact=False)).to_be_visible()
        expect(self.page.get_by_role("button",name="确认导入（停用）")).to_be_disabled()
        self.page.get_by_role("button",name="预检导入").click()
        expect(self.page.get_by_role("button",name="确认导入（停用）")).to_be_enabled()
        self.page.get_by_role("button",name="确认导入（停用）").click()
        self.page.locator(".cf-operation-dialog").get_by_role("button",name="确定",exact=True).click()
        self.page.wait_for_url("**/app/editor?id=installed-flow")
        self.assertEqual([p for p,_ in self.posts if p.startswith("/crawler/import")],
                         ["/crawler/import/preview","/crawler/import"])
        self.assertEqual(self.errors,[])

    def test_business_security_contract(self):
        self.visit("security")
        expect(self.page.get_by_text("旧凭据",exact=True)).to_be_visible()
        expect(self.page.get_by_role("row").filter(has_text="旧凭据").get_by_text("已停用")).to_be_visible()
        expect(self.page.get_by_text("剩余 3 天",exact=False)).to_be_visible()
        expect(self.page.get_by_text("连续失败 2/4",exact=True)).to_be_visible()
        expect(self.page.get_by_text("代理握手失败详情",exact=True)).to_be_visible()
        expect(self.page.get_by_text("2026-12-30 08:45:00",exact=True)).to_be_visible()
        self.page.get_by_role("button",name="探活",exact=True).click()
        confirm=self.page.locator(".cf-operation-dialog")
        expect(confirm).to_contain_text("授权探活")
        confirm.get_by_role("button",name="取消",exact=True).click()
        expect(confirm).not_to_be_visible()
        self.assertNotIn("/crawler/credentials/probe", [path for path,_ in self.posts])
        self.page.get_by_role("button",name="探活",exact=True).click()
        self.page.locator(".cf-operation-dialog").get_by_role("button",name="确定",exact=True).click()
        expect(self.page.get_by_text("服务器拒绝登录态",exact=False)).to_be_visible()
        self.assertEqual(self.errors,[])

    def test_business_alert_readonly_record_owner(self):
        self.role="viewer"
        self.visit("alerts")
        expect(self.page.get_by_role("gridcell",name="负责人甲 2026-12-31 09:23:00",exact=True)).to_be_visible()
        expect(self.page.get_by_text("现有流程",exact=True).first).to_be_visible()
        expect(self.page.get_by_text("50%",exact=True)).to_be_visible()
        expect(self.page.get_by_text("60 分钟 / 7 次 / 30 分钟",exact=True)).to_be_visible()
        self.assertEqual(self.errors,[])

    def test_business_datasource_metadata(self):
        self.page.goto(smoke.BASE+"/app/datasource-schema?id=demo-source")
        self.page.get_by_role("button",name="读取表",exact=True).click()
        expect(self.page.get_by_text("已读取 2 个表 / 视图",exact=False)).to_be_visible()
        self.page.get_by_role("button",name="读取字段").click()
        expect(self.page.get_by_text("unique_old_field",exact=True)).to_be_visible()
        self.page.get_by_label("选择表").select_option("table_two")
        expect(self.page.get_by_text("unique_old_field",exact=True)).to_have_count(0)
        self.assertEqual(self.errors,[])

    def test_business_versions_and_functions(self):
        self.page.goto(smoke.BASE+"/app/versions?id=demo-flow")
        expect(self.page.get_by_text("0 0 11 * * ?",exact=True)).to_be_visible()
        self.page.get_by_role("button",name="与当前对比").click()
        expect(self.page.get_by_text("XML 大小：1234 → 2345 字符",exact=True)).to_be_visible()
        expect(self.page.get_by_role("columnheader",name="节点构成")).to_be_visible()
        self.visit("functions")
        expect(self.page.get_by_text("所属类 com.example.StringFunctions",exact=True)).to_be_visible()
        expect(self.page.get_by_text("String",exact=True)).to_be_visible()
        self.assertEqual(self.errors,[])

    def test_business_mobile_pages(self):
        self.visit("mobile")
        expect(self.page.get_by_text("流程第1页",exact=True)).to_be_visible()
        expect(self.page.get_by_text("共 51 个",exact=False)).to_be_visible()
        expect(self.page.get_by_text("0 0 8 * * ?",exact=True)).to_be_visible()
        self.page.get_by_role("button",name="下一页",exact=True).click()
        expect(self.page.get_by_text("流程第2页",exact=True)).to_be_visible()
        expect(self.page.get_by_role("button",name="下一页",exact=True)).to_be_disabled()
        self.assertEqual(self.errors,[])


def load_tests(loader, _suite, _pattern):
    return unittest.TestSuite(BusinessParity(n) for n in loader.getTestCaseNames(BusinessParity) if n.startswith("test_business_"))


if __name__ == "__main__":
    unittest.main(verbosity=2)
