"""使用本地静态资源和模拟接口验证菜单。可设置 PLAYWRIGHT_CHANNEL=chrome。"""

import os
import unittest
from pathlib import Path
from urllib.parse import urlsplit

from playwright.sync_api import expect, sync_playwright


class SidebarTest(unittest.TestCase):
    def test_switch_and_reuse_tabs(self):
        static = Path(__file__).resolve().parents[2] / "public"

        def serve(route):
            path = urlsplit(route.request.url).path
            asset = static / (path.lstrip("/") or "legacy-index.html")
            if asset.is_file():
                return route.fulfill(path=asset)
            if path == "/auth/me":
                return route.fulfill(json=dict(username="demo", role="viewer"))
            if path.endswith("/stats"):
                return route.fulfill(json=dict(code=1, data=dict(alerts={}, total=0)))
            return route.fulfill(json=dict(content=[], totalElements=0))

        with sync_playwright() as playwright:
            browser = playwright.chromium.launch(executable_path=os.getenv("PLAYWRIGHT_EXECUTABLE_PATH"), channel=os.getenv("PLAYWRIGHT_CHANNEL"))
            try:
                page = browser.new_page(reduced_motion="reduce")
                page.route("**/*", serve)
                errors = []
                page.on("pageerror", lambda error: errors.append(str(error)))
                page.goto("http://127.0.0.1:8088/", wait_until="networkidle")
                tabs = page.locator(".layui-tab-title > li")
                selected_menu = page.locator(".menu-list .layui-this")
                heading = page.frame_locator(".layui-show iframe").locator(".gf-page-title")

                page.locator("#gf-search-open").click()
                page.locator("#gf-find input").fill("爬虫")
                page.locator("#gf-find input").press("Enter")
                expect(page.locator("#gf-find")).not_to_have_js_property("open", True)
                expect(heading).to_have_text("爬虫列表")
                expect(page.locator("#gf-logout")).to_be_visible()
                for title in ("数据源管理", "运行记录", "爬虫列表", "数据源管理"):
                    page.locator(".menu-list").get_by_title(title, exact=True).click()
                    self.assertEqual(errors, [])
                    expect(heading).to_have_text(title)
                    expect(selected_menu).to_have_text(title)
                    expect(tabs.filter(has_text=title)).to_have_count(1)

                history = tabs.filter(has_text="运行记录")
                history.click()
                expect(heading).to_have_text("运行记录")
                expect(selected_menu).to_have_text("运行记录")
                history.locator(".layui-tab-close").click()
                expect(heading).to_have_text("数据源管理")
                expect(selected_menu).to_have_text("数据源管理")
                self.assertEqual(errors, [])
            finally:
                browser.close()


if __name__ == "__main__":
    unittest.main()
