"""Responsive table regression, reproducing the long Chinese flow and trial-budget failure."""
import os
import unittest
from urllib.parse import urlsplit
from playwright.sync_api import expect
import test_react_smoke as smoke

NAME="旗舰案例 · 多源图书采购与价格情报"
ERROR="节点[15 · 请求商品详情:18]执行出错: java.lang.IllegalStateException: 已达单次运行请求总量上限 10，安全试跑停止抓取（试跑硬上限不可调高）"
LONG_ERROR="\n".join([ERROR]*9)+"\n附加诊断：目标页面响应超时（保留所有原始错误）"
FAILED={**smoke.RUN,"id":"trial-limit","flowId":None,"flowName":NAME,"status":"PARTIALLY_SUCCEEDED","triggerType":"TEST","outputCount":10,"storageStatus":"UNAVAILABLE","savedCount":0,"durationMs":26600,"failureCategory":"OTHER","errorMessage":LONG_ERROR}
SUCCESS={**smoke.RUN,"id":"formal-run","flowName":NAME,"outputCount":15,"storageStatus":"SAVED","savedCount":15,"durationMs":20910}
OTHER={**smoke.RUN,"id":"other-error","flowName":"普通采集","status":"FAILED","triggerType":"MANUAL","failureCategory":"NETWORK","errorMessage":"网络失败 "+("https://example.invalid/very-long-path/"*25)}

class ExecutionListLayout(smoke.ReactSmoke):
    def serve(self,route):
        url=urlsplit(route.request.url)
        if url.hostname=="127.0.0.1" and route.request.method=="GET":
            if url.path=="/crawler/executions":
                return route.fulfill(json={"content":[FAILED,SUCCESS,OTHER],"totalElements":3})
            if url.path=="/dashboard/stats":
                return route.fulfill(json={"code":1,"data":{**smoke.DASHBOARD,"recentExecutions":[{**FAILED,"flowName":NAME*8},SUCCESS]}})
            if url.path=="/crawler/list":
                return route.fulfill(json={"content":[{**smoke.FLOW,"name":NAME*8,"cron":"0 0/15 1,2,3,4,5 * * ?"}],"totalElements":1,"totalPages":1})
            if url.path=="/crawler/workspace/labels":
                return route.fulfill(json={"code":1,"data":[{"id":smoke.FLOW["id"],"folder":NAME*8,"tags":NAME*8,"pinned":True}]})
        return super().serve(route)

    def test_execution_list_geometry_and_failure_detail(self):
        for width in (2048,1440,1100,390):
            with self.subTest(width=width):
                self.page.set_viewport_size({"width":width,"height":900})
                self.visit("executions")
                expect(self.page.get_by_text(NAME,exact=True).first).to_be_visible()
                table=self.page.locator(".cf-native-table").first
                metric=table.evaluate("""w=>{
                  const row=w.querySelector('tbody tr'),t=w.querySelector('table'),cells=[...row.cells];
                  return {width: w.clientWidth, scroll: Math.max(w.scrollWidth,...[...w.querySelectorAll(".semi-table-container,.semi-table-body")].map(n=>n.scrollWidth)), table: t.clientWidth,
                    height:row.getBoundingClientRect().height, widths:cells.map(c=>c.getBoundingClientRect().width),
                    pageOverflow:document.documentElement.scrollWidth-innerWidth,
                    mainOverflow:document.querySelector('.cf-main').scrollWidth-document.querySelector('.cf-main').clientWidth};
                }""")
                print(width,metric,flush=True)
                self.assertGreaterEqual(metric["widths"][1],205,"flow identifier compressed")
                self.assertLessEqual(metric["height"],80,"failure text stretches row")
                self.assertLessEqual(metric["widths"][7],460,"failure text dominates table")
                self.assertLessEqual(metric["table"],max(metric["width"],1346)+2,"table width is independent of long errors")
                self.assertLessEqual(metric["pageOverflow"],1)
                self.assertLessEqual(metric["mainOverflow"],1)
                if width==390:
                    self.assertGreater(metric["scroll"],metric["width"])
                    self.assertTrue(table.evaluate("""w=>{const e=w.querySelector('.semi-table-body');e.scrollLeft=100;let ok=e.scrollLeft>0;e.scrollLeft=0;return ok}"""),"internal table is horizontally scrollable")
                expect(table.get_by_text("部分成功",exact=True)).to_be_visible()
                expect(table.get_by_text("历史明细不可用 0 行",exact=True)).to_be_visible()
                expect(table.get_by_text("安全试跑 · 请求达到 10 次上限",exact=False)).to_be_visible()
                # The list must retain access to every raw line, not simply hide or discard it.
                table.get_by_role("button",name="查看失败详情",exact=True).first.click()
                dialog=self.page.get_by_role("dialog",name="失败归因详情")
                expect(dialog).to_be_visible()
                expect(dialog.locator("pre")).to_have_text(LONG_ERROR)
                expect(dialog.get_by_text("部分成功",exact=True)).to_be_visible()
                self.page.context.grant_permissions(["clipboard-read","clipboard-write"])
                dialog.get_by_role("button",name="复制错误").click()
                self.assertEqual(self.page.evaluate("navigator.clipboard.readText()"),LONG_ERROR)
                expect(dialog.get_by_text("已复制错误",exact=True)).to_be_visible()
                dialog.locator(".semi-modal-footer").get_by_role("button",name="关闭",exact=True).click()
                expect(dialog).not_to_be_visible()
                expect(table.get_by_role("button",name="查看失败详情",exact=True)).to_have_count(2)
                table.get_by_role("button",name="查看失败详情",exact=True).last.click()
                expect(dialog.locator("pre")).to_have_text(OTHER["errorMessage"])
                expect(dialog.get_by_text("网络",exact=True)).to_be_visible()
                expect(dialog.get_by_text("失败",exact=True)).to_be_visible()
                dialog.locator(".semi-modal-footer").get_by_role("button",name="关闭",exact=True).click()
                self.assertEqual(self.errors,[])

    def test_workflow_name_and_labels_are_bounded(self):
        for width in (2048,1440,1100,390):
            with self.subTest(width=width):
                self.page.set_viewport_size({"width":width,"height":900})
                self.visit("workflow")
                table=self.page.locator(".cf-workflow-table")
                name=table.get_by_role("button", name=NAME*8, exact=True)
                expect(name).to_be_visible()
                metric=table.evaluate("""w=>{const row=w.querySelector('tbody tr');return {widths:[...row.cells].map(c=>c.getBoundingClientRect().width),height:row.getBoundingClientRect().height,scroll:Math.max(w.scrollWidth,...[...w.querySelectorAll(".semi-table-container,.semi-table-body")].map(n=>n.scrollWidth)),width:w.clientWidth,root:document.documentElement.scrollWidth-innerWidth}}""")
                print(width,metric,flush=True)
                self.assertGreaterEqual(metric["widths"][1],235)
                self.assertLessEqual(metric["widths"][1],max(420,metric["width"]*.31),"workflow title/labels cannot expand the table")
                self.assertLessEqual(metric["height"],175)
                self.assertLessEqual(metric["root"],1)
                if width==390:
                    self.assertGreater(metric["scroll"],metric["width"])
                    self.assertTrue(table.evaluate("""w=>{const e=w.querySelector('.semi-table-body');e.scrollLeft=100;let ok=e.scrollLeft>0;e.scrollLeft=0;return ok}"""),"internal table is horizontally scrollable")
                self.assertEqual(self.errors,[])

    def test_dashboard_recent_execution_names(self):
        for width in (1440,1100,390):
            with self.subTest(width=width):
                self.page.set_viewport_size({"width":width,"height":900})
                self.visit("dashboard")
                table=self.page.locator(".cf-dash-recent .cf-native-table")
                expect(table.get_by_text(NAME*8,exact=True)).to_be_visible()
                geom=table.evaluate("""w=>{const row=w.querySelector('tbody tr'),c=row.cells[0],name=c.querySelector('strong');return {name:c.getBoundingClientRect().width,height:row.getBoundingClientRect().height,table:row.getBoundingClientRect().width,title:name.title,root:document.documentElement.scrollWidth-innerWidth}}""")
                print("dashboard",width,geom,flush=True)
                self.assertGreaterEqual(geom["name"],175)
                self.assertLessEqual(geom["height"],100)
                self.assertEqual(geom["title"],NAME*8)
                self.assertLessEqual(geom["root"],1)
                self.assertEqual(self.errors,[])

if __name__=="__main__":
    suite=unittest.TestSuite(ExecutionListLayout(n) for n in ("test_execution_list_geometry_and_failure_detail","test_workflow_name_and_labels_are_bounded","test_dashboard_recent_execution_names"))
    result=unittest.TextTestRunner(verbosity=2).run(suite)
    raise SystemExit(0 if result.wasSuccessful() else 1)
