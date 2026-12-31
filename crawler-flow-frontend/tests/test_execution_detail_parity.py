"""Actual built React execution layouts with nonempty, API-shaped offline fixtures."""
import json
import os
import unittest
from pathlib import Path
from urllib.parse import urlsplit, parse_qs
from playwright.sync_api import expect
import test_react_smoke as smoke

TIMINGS=[{"nodeId":f"node-{i}","nodeName":name,"durationMs":n,"status":"SUCCESS"}
         for i,(name,n) in enumerate([("开始",2),("获取接口",103),("解析价格列表",18)])]
TIMINGS += [{"nodeId":"output","nodeName":"输出菜价","durationMs":1+i%3,"status":"SUCCESS"} for i in range(134)]
RECORD={**smoke.RUN,"flowName":"离线示例 · 菜价采集","status":"SUCCESS","startTime":"2026-12-31 10:29:00","endTime":"2026-12-31 10:29:01","outputCount":134,"savedCount":134,"storageStatus":"SAVED","nodeTimingsJson":json.dumps(TIMINGS,ensure_ascii=False),"qualityJson":json.dumps({"rowCount":134,"fieldCount":4,"duplicateRate":0.05,"fields":[{"name":"品类","emptyRate":0,"distinctCount":134,"topValues":[{"value":"青菜","count":3}]},{"name":"平均价","emptyRate":0.1,"distinctCount":96,"topValues":[{"value":"3.5","count":2}]}]},ensure_ascii=False)}
LONG_URL="https://demo.invalid/"+"/".join(["vegetable-price","current-date","very-long-path-segment"]*6)
REQUEST={"id":"req-1","executionId":"demo-run","nodeId":"http","nodeName":"获取接口","nodeShape":"request","attempt":1,"method":"POST","statusCode":200,"success":True,"url":LONG_URL,"startedAt":"2026-12-31 10:29:00","durationMs":103,"errorMessage":None,"bodyTruncated":True}
DETAIL={**REQUEST,"responseBody":json.dumps({"items":[{"品类":"青菜","平均价":"3.5","日期":"2026-12-31"}]},ensure_ascii=False)}
OUTPUT=[{"品类":f"离线示例蔬菜-{i+1}","最低价":1.2,"平均价":2.4,"日期":"2026-12-31","_row":f"原字段-{i+1}"} for i in range(134)]

class ExecutionDetailParity(smoke.ReactSmoke):
    def serve(self,route):
        url=urlsplit(route.request.url)
        path=url.path
        if url.hostname=="127.0.0.1" and route.request.method=="GET":
            base="/crawler/executions/demo-run"
            def reply(data):
                return route.fulfill(json={"code":1,"data":data})
            if path==base:return reply(RECORD)
            if path==base+"/outputs":
                pos=20 if parse_qs(url.query).get("cursor")==["cursor-next"] else 0
                return reply({"rows":OUTPUT[pos:pos+20],"total":134,"nextCursor":"cursor-next" if pos==0 else None})
            if path==base+"/requests":return reply({"rows":[REQUEST],"total":1})
            if path==base+"/requests/req-1":return reply(DETAIL)
            if path==base+"/progress":return reply({"state":"SUCCESS","outputCount":134,"preview":OUTPUT[:1],"previewLimit":100,"nodeTimings":TIMINGS,"completedNodes":4,"successCount":137,"failureCount":0})
        return super().serve(route)

    def capture(self,name):
        directory=os.getenv("CF_EXEC_DETAIL_SHOTS")
        if directory:
            path=Path(directory);path.mkdir(parents=True,exist_ok=True)
            self.page.screenshot(path=path/(name+".png"),animations="disabled")

    def test_overview_drawer_grouped_quality_and_result_paging(self):
        self.page.set_viewport_size({"width":1100,"height":820})
        self.visit("executions")
        row=self.page.get_by_role("row").filter(has_text=smoke.RUN["flowName"])
        row.get_by_role("button",name="详情",exact=True).click()
        drawer=self.page.get_by_role("dialog",name="运行详情")
        expect(drawer).to_be_visible()
        expect(drawer.get_by_text("4 个节点 · 137 次节点执行（重复执行已分组）",exact=True)).to_be_visible()
        expect(drawer.get_by_text("青菜 ×3",exact=True)).to_be_visible()
        self.assertLessEqual(drawer.bounding_box()["width"],625)
        self.assertAlmostEqual(drawer.bounding_box()["x"]+drawer.bounding_box()["width"],1100,delta=5)
        self.capture("execution-overview-desktop")
        drawer.locator(".cf-run-waterfall details summary").click()
        expect(drawer.locator(".cf-run-group-rows tbody tr")).to_have_count(134)
        expect(drawer.get_by_text("平均 2 ms · 失败 0 次 · 首次 1 ms · 末次 2 ms",exact=True)).to_be_visible()
        drawer.get_by_role("button",name="查看结果",exact=True).click()
        dialog=self.page.get_by_role("dialog")
        expect(dialog.get_by_text("离线示例蔬菜-1",exact=True)).to_be_visible()
        expect(dialog.get_by_text("原字段-1",exact=True)).to_be_visible()
        self.capture("execution-results-desktop")
        dialog.get_by_role("button",name="下一页",exact=True).click()
        expect(dialog.get_by_text("离线示例蔬菜-21",exact=True)).to_be_visible()
        expect(dialog.get_by_text("原字段-21",exact=True)).to_be_visible()
        self.assertEqual(self.errors,[])

    def test_requests_compact_desktop_and_mobile(self):
        for width,height in ((1100,820),(390,844)):
            with self.subTest(width=width):
                self.page.set_viewport_size({"width":width,"height":height})
                self.visit("executions?executionId=demo-run&detailTab=requests")
                trace=self.page.get_by_role("region",name="请求详情")
                expect(trace.get_by_text("POST",exact=True)).to_be_visible()
                expect(trace.get_by_text("103 ms",exact=True)).to_be_visible()
                expect(trace.get_by_text("200",exact=True)).to_be_visible()
                expect(trace.locator(".cf-run-trace-raw")).to_contain_text("青菜")
                self.assertEqual(trace.locator(".cf-run-url").get_attribute("title"),LONG_URL)
                for token in ("b","i","time"):
                    self.assertEqual(trace.locator(".cf-run-trace-status "+token).evaluate("e=>getComputedStyle(e).whiteSpace"),"nowrap")
                self.assertTrue(trace.locator(".cf-run-url").evaluate("e=>e.scrollWidth>e.clientWidth && getComputedStyle(e).textOverflow==='ellipsis'"))
                expect(self.page.locator(".cf-run-times time").first).to_contain_text("2026-12-31 10:29:00")
                self.assertTrue(self.page.locator(".cf-run-times time").evaluate_all("els=>els.every(e=>getComputedStyle(e).whiteSpace==='nowrap' && parseFloat(getComputedStyle(e).fontSize)<=14)"))
                self.assertTrue(self.page.evaluate("document.documentElement.scrollWidth <= innerWidth+1"))
                self.capture("execution-requests-"+str(width))
                trace.get_by_role("button",name="格式化 JSON",exact=True).click()
                expect(trace.locator(".cf-run-trace-raw")).to_contain_text('"items": [')
        self.assertEqual(self.errors,[])

    def test_progress_direct_entry_and_grouped_iterations(self):
        self.visit("executions?executionId=demo-run&detailTab=progress")
        dialog=self.page.get_by_role("dialog")
        expect(dialog.get_by_text("4 个节点 · 137 次节点执行（重复执行已分组）",exact=True)).to_be_visible()
        expect(dialog.get_by_text("最后成功更新：",exact=False)).to_be_visible()
        expect(dialog.get_by_text("前 100 行增量预览",exact=True)).to_be_visible()
        self.assertEqual(self.errors,[])

if __name__=="__main__":
    unittest.main(defaultTest=["ExecutionDetailParity.test_overview_drawer_grouped_quality_and_result_paging","ExecutionDetailParity.test_requests_compact_desktop_and_mobile","ExecutionDetailParity.test_progress_direct_entry_and_grouped_iterations"],verbosity=2)
