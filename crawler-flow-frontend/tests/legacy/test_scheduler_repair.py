"""Offline browser regressions for calendar coverage, restart outcome and transient progress errors."""
import os
import unittest
from pathlib import Path
from urllib.parse import urlsplit
from playwright.sync_api import sync_playwright, expect

STATIC = Path(__file__).resolve().parents[2] / "public"


class SchedulerRepairTest(unittest.TestCase):
    def browser(self, p):
        return p.chromium.launch(channel=os.getenv("PLAYWRIGHT_CHANNEL"),
                                 executable_path=os.getenv("PLAYWRIGHT_EXECUTABLE_PATH") or os.getenv("PLAYWRIGHT_EXECUTABLE"))

    def test_restart_preflight_and_all_outcomes(self):
        with sync_playwright() as p:
            browser = self.browser(p)
            try:
                page = browser.new_page()
                page.on("dialog", lambda d: d.accept())
                writes = []
                rows = [{"id": f"run-{i}", "flowName": f"流程{i}", "status": "FAILED", "hasCheckpoint": True}
                        for i in range(7)]

                def serve(r):
                    path = urlsplit(r.request.url).path
                    if path == "/auth/me":
                        return r.fulfill(json={"username": "test", "role": "admin"})
                    if path == "/crawler/executions":
                        return r.fulfill(json={"content": rows, "totalElements": 7})
                    if path == "/crawler/executions/stats":
                        return r.fulfill(json={"code": 1, "data": {"total": 7, "byFailureCategory": []}})
                    if path == "/crawler/executions/resume-selected/preflight":
                        return r.fulfill(json={"code": 1, "data": [
                            {"id": row["id"], "flowName": row["flowName"],
                             "eligible": i < 6, "message": "可续跑" if i < 6 else "没有 checkpoint"}
                            for i, row in enumerate(rows)]})
                    if path == "/crawler/executions/resume-selected":
                        writes.append(r.request.post_data_json)
                        return r.fulfill(json={"code": 1, "data": [
                            {"id": f"run-{i}", "response": {"code": 1, "data":
                                {"success": i == 0, "executionId": f"new-{i}", "errors": [f"原因{i}"]}}}
                            for i in range(6)]})
                    file = STATIC / path.lstrip("/")
                    return r.fulfill(path=file) if file.is_file() else r.fulfill(json={"code": 1, "data": []})

                page.route("**/*", serve)
                page.goto("http://127.0.0.1/history.html")
                expect(page.locator(".finish-select")).to_have_count(7)
                page.get_by_role("button", name="选中当前页").click()
                page.get_by_role("button", name="续跑已选记录").click()
                dialog = page.get_by_role("dialog", name="批量续跑预检与结果")
                expect(dialog.get_by_text("没有 checkpoint")).to_be_visible()
                self.assertEqual(writes, [])
                dialog.get_by_role("button", name="确认续跑 6 条").click()
                expect(dialog.get_by_text("原因5")).to_be_visible()
                expect(dialog.get_by_role("link", name="new-5")).to_have_attribute(
                    "href", "history.html?view=results#execution=new-5")
                expect(dialog.get_by_text("没有 checkpoint")).to_be_visible()
                expect(dialog.get_by_role("button", name="导出完整报告")).to_be_visible()
                expect(dialog.get_by_role("button", name="重新预检未成功项")).to_be_visible()
                self.assertEqual(writes[0]["ids"], [f"run-{i}" for i in range(6)])
            finally:
                browser.close()

    def test_progress_keeps_last_snapshot_and_recovers(self):
        with sync_playwright() as p:
            browser = self.browser(p)
            try:
                page = browser.new_page()
                calls = []

                def serve(r):
                    path = urlsplit(r.request.url).path
                    if path == "/auth/me":
                        return r.fulfill(json={"username": "test", "role": "admin"})
                    if path == "/crawler/executions":
                        return r.fulfill(json={"content": [{"id": "one", "flowName": "流程", "status": "RUNNING"}],
                                               "totalElements": 1})
                    if path == "/crawler/executions/stats":
                        return r.fulfill(json={"code": 1, "data": {"total": 1, "byFailureCategory": []}})
                    if path == "/crawler/executions/one/progress":
                        calls.append(1)
                        if len(calls) == 2:
                            return r.fulfill(status=503, json={"code": 0, "message": "暂时不可用"})
                        return r.fulfill(json={"code": 1, "data": {
                            "state": "RUNNING" if len(calls) == 1 else "SUCCESS", "outputCount": len(calls),
                            "previewLimit": 100, "preview": [{"n": len(calls)}],
                            "nodeTimings": [{"nodeName": "抓取", "status": "SUCCESS", "durationMs": 15}]}})
                    file = STATIC / path.lstrip("/")
                    return r.fulfill(path=file) if file.is_file() else r.fulfill(json={"code": 1, "data": []})

                page.route("**/*", serve)
                page.goto("http://127.0.0.1/history.html")
                page.get_by_role("button", name="节点与明细").click()
                dialog = page.get_by_role("dialog", name="节点与增量明细")
                expect(dialog.get_by_text("RUNNING · 已输出 1 行", exact=False)).to_be_visible()
                expect(dialog.get_by_text("保留上次数据", exact=False)).to_be_visible(timeout=6000)
                expect(dialog.get_by_text("RUNNING · 已输出 1 行", exact=False)).to_be_visible()
                expect(dialog.get_by_text("最后成功更新", exact=False)).to_be_visible()
                expect(dialog.get_by_text("SUCCESS · 已输出 3 行", exact=False)).to_be_visible(timeout=7000)
                expect(dialog.get_by_role("cell", name="15")).to_be_visible()
            finally:
                browser.close()


if __name__ == "__main__":
    unittest.main()
