"""Playwright checks for the history page, using local assets and simulated API responses."""

import os
import unittest
from pathlib import Path
from urllib.parse import parse_qs, urlsplit

from playwright.sync_api import expect, sync_playwright


class ExecutionResultsTest(unittest.TestCase):
    def setUp(self):
        playwright = self.enterContext(sync_playwright())
        browser = playwright.chromium.launch(executable_path=os.getenv("PLAYWRIGHT_EXECUTABLE_PATH"), channel=os.getenv("PLAYWRIGHT_CHANNEL"))
        self.addCleanup(browser.close)
        self.page = browser.new_page()
        self.page.route("**/*", self.route)
        self.runs = {
            "new": dict(id="new", flowName="今日菜价", status="SUCCESS", outputCount=23),
            "old": dict(id="old", flowName="历史采集", status="SUCCESS", outputCount=10),
        }
        self.fail = False
        self.page.goto("http://127.0.0.1/history.html")
        self.row = self.page.locator('tr[data-id="new"]')
        self.dialog = self.page.get_by_role("dialog", name="执行结果")

    def route(self, route):
        url = urlsplit(route.request.url)
        path = url.path
        if path.startswith("/crawler/executions"):
            if path == "/crawler/executions":
                route.fulfill(json={"content": list(self.runs.values()), "totalElements": 21})
                return
            key = path.split("/")[3]
            data = self.runs.get(key, {})
            if path.endswith("/outputs"):
                if self.fail:
                    route.fulfill(status=500, json={"code": 0})
                    return
                second = parse_qs(url.query).get("cursor") == ["next+/="]
                rows = [{"菜名": "大白菜", "价格": 0}, {"菜名": "<img src=x onerror=alert(1)>", "有货": False}]
                rows += [{"菜名": str(i)} for i in range(3, 21)]
                data = {"rows": rows, "total": 23, "nextCursor": "next+/="}
                if second:
                    data = {"rows": [{"菜名": s} for s in ("青椒", "生菜", "萝卜")], "total": 23, "nextCursor": None}
                if key == "old":
                    data = {"rows": [], "total": 0, "nextCursor": None}
            route.fulfill(json={"code": 1, "data": data})
        else:
            asset = Path(__file__).resolve().parents[2] / "public" / path.lstrip("/")
            if asset.is_file():
                route.fulfill(path=asset)
            else:
                route.abort()

    def test_detail_button_and_paged_output(self):
        self.row.get_by_role("button", name="详情").click()
        expect(self.page.locator("#gf-drawer")).to_have_attribute("aria-hidden", "false")
        self.page.locator("#gf-drawer").get_by_role("button", name="查看结果").click()
        expect(self.dialog.get_by_text("大白菜", exact=True)).to_be_visible()
        expect(self.dialog.locator("th")).to_contain_text(["菜名", "价格", "有货"])
        expect(self.dialog.locator("td", has_text="false")).to_be_visible()
        expect(self.dialog.get_by_text("0", exact=True)).to_be_visible()
        expect(self.dialog.locator("td img")).to_have_count(0)
        expect(self.dialog.locator('a[href$="/new/outputs.csv"]')).to_be_visible()
        self.dialog.get_by_role("button", name="下一页").click()
        expect(self.dialog.get_by_text("青椒")).to_be_visible()
        expect(self.dialog.get_by_role("button", name="下一页")).to_be_disabled()
        self.dialog.get_by_role("button", name="上一页").click()
        expect(self.dialog.get_by_text("大白菜")).to_be_visible()
        self.page.keyboard.press("Escape")
        expect(self.dialog).not_to_be_visible()
        expect(self.page.locator("#gf-drawer")).to_have_attribute("aria-hidden", "false")

    def test_retry_and_unsaved_history(self):
        self.fail = True
        self.row.get_by_role("button", name="查看结果").click()
        expect(self.dialog.get_by_text("加载失败", exact=False)).to_be_visible()
        self.fail = False
        self.dialog.get_by_role("button", name="重试").click()
        expect(self.dialog.get_by_text("大白菜")).to_be_visible()
        self.dialog.get_by_role("button", name="关闭").click()
        self.page.locator('tr[data-id="old"]').get_by_role("button", name="查看结果").click()
        expect(self.dialog.get_by_text("未保存", exact=False)).to_be_visible()
        expect(self.dialog.get_by_text("大白菜")).to_have_count(0)

    def test_refresh_discards_a_late_history_page(self):
        delayed = []
        self.page.route("**/crawler/executions?page=2&limit=20", lambda route: delayed.append(route))
        with self.page.expect_request("**/crawler/executions?page=2&limit=20"):
            self.page.locator("#history-next").click()
        self.runs["new"]["flowName"] = "刷新后的任务"
        self.page.locator("#gf-refresh").click()
        expect(self.row).to_contain_text("刷新后的任务")
        delayed[0].fulfill(json={"content": [self.runs["old"]], "totalElements": 21})
        self.page.wait_for_load_state("networkidle")
        expect(self.row).to_be_visible()
        expect(self.page.locator("#history-total")).to_contain_text("第 1 页")

    def test_running_execution_updates_without_resubmitting(self):
        self.runs["new"]["status"] = "RUNNING"
        self.row.get_by_role("button", name="查看结果").click()
        expect(self.dialog.get_by_text("任务运行中", exact=False)).to_be_visible()
        self.runs["new"]["status"] = "SUCCESS"
        expect(self.dialog.get_by_text("大白菜")).to_be_visible()

    def test_queued_and_paused_results_poll_until_finished(self):
        for state in ('QUEUED', 'PAUSED'):
            self.runs['new']['status'] = state
            self.row.get_by_role('button', name='查看结果').click()
            expect(self.dialog).to_contain_text('任务排队中' if state == 'QUEUED' else '任务运行中')
            self.runs['new']['status'] = 'SUCCESS'
            expect(self.dialog.locator('tbody tr')).to_have_count(20, timeout=10000)
            self.dialog.get_by_role('button', name='关闭', exact=True).click()

    def test_result_button_is_visible_next_to_flow_even_for_zero_rows(self):
        self.runs["old"]["outputCount"] = 0
        self.page.set_viewport_size({"width": 320, "height": 840})
        self.page.reload()
        for key in ("old", "new"):
            row = self.page.locator(f'tr[data-id="{key}"]')
            button = row.locator("td:nth-child(2)").get_by_role("button", name="查看结果")
            expect(button).to_be_visible()
            box = button.bounding_box()
            self.assertGreaterEqual(box["x"], 0)
            self.assertLessEqual(box["x"] + box["width"], 320)
            button.click()
            if key == "old":
                expect(self.dialog.get_by_text("本次运行没有输出数据。")).to_be_visible()
            else:
                expect(self.dialog.get_by_text("大白菜")).to_be_visible()
            self.dialog.get_by_role("button", name="关闭").click()

    def test_temporary_preview_and_explicit_promotion(self):
        self.runs["new"].update(triggerType="TEST", storageStatus="TEMP", savedCount=0, outputCount=1)
        calls = []
        self.page.route("**/auth/me", lambda route: route.fulfill(json={"role": "admin"}))
        self.page.route("**/crawler/trials/new/preview", lambda route:
                        route.fulfill(json={"code": 1, "data": [{"标题": "临时样本"}]}))

        def promote(route):
            calls.append(route.request.method)
            self.runs["new"].update(storageStatus="SAVED", savedCount=1)
            route.fulfill(json={"code": 1, "data": {"status": "FORMAL"}})

        self.page.route("**/crawler/trials/promote?trialId=new", promote)
        self.page.reload(wait_until="networkidle")
        expect(self.row).to_contain_text("临时试跑")
        self.row.get_by_role("button", name="查看结果").click()
        expect(self.dialog.get_by_text("临时样本", exact=True)).to_be_visible()
        expect(self.dialog.locator('a[download]').first).not_to_be_visible()
        self.assertEqual(calls, [])
        self.dialog.get_by_role("button", name="转正式数据集").click()
        expect(self.dialog).to_contain_text("已转正式")
        self.assertEqual(calls, ["POST"])
        expect(self.row).to_contain_text("已保存")

    def test_direct_link_opens_the_specified_run(self):
        run_id = "a" * 32
        self.runs[run_id] = dict(self.runs["new"], id=run_id, flowName="指定执行")
        self.page.goto("http://127.0.0.1/history.html#execution=" + run_id)
        expect(self.dialog.locator(".gr-meta")).to_contain_text("指定执行")
        expect(self.dialog.get_by_text("大白菜")).to_be_visible()
        self.dialog.get_by_role("button", name="关闭").click()
        expect(self.page).to_have_url("http://127.0.0.1/history.html")


if __name__ == "__main__":
    unittest.main()
