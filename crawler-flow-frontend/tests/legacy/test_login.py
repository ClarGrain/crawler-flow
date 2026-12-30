"""用 Playwright 测试登录表单。页面和接口均在本地模拟，无需启动服务。"""

import os
import unittest
from pathlib import Path

from playwright.sync_api import expect, sync_playwright


class LoginTest(unittest.TestCase):
    def test_empty_fields_do_not_send_login_requests(self):
        static = Path(__file__).resolve().parents[2] / "public"
        requests = []

        def handle(route):
            if route.request.url.endswith("/auth/login"):
                requests.append(route.request.post_data_json)
                route.fulfill(status=400, json={"message": "用户名或密码错误"})
            elif route.request.url.endswith("/login.html"):
                route.fulfill(path=static / "login.html")
            else:
                route.fulfill(status=200, body="")

        with sync_playwright() as playwright:
            browser = playwright.chromium.launch(executable_path=os.getenv("PLAYWRIGHT_EXECUTABLE_PATH"), channel=os.getenv("PLAYWRIGHT_CHANNEL"))
            try:
                page = browser.new_page()
                page.route("**/*", handle)
                page.goto("http://127.0.0.1/login.html")
                username = page.locator("#username")
                password = page.locator("#password")
                error = page.locator("#err")
                password.fill("test-only")
                page.locator("#btn").click()
                expect(error).to_have_text("请输入用户名")
                expect(username).to_be_focused()
                username.fill("   ")
                password.press("Enter")
                expect(username).to_be_focused()
                username.fill(" test-user ")
                password.fill("")
                page.locator("#btn").click()
                expect(error).to_have_text("请输入密码")
                expect(password).to_be_focused()
                self.assertEqual(requests, [])
                expect(username).not_to_have_attribute("placeholder", "admin")
                expect(page.locator("body")).not_to_contain_text("admin123")

                password.fill(" test-only ")
                password.press("Enter")
                expect(error).to_have_text("用户名或密码错误")
                self.assertEqual(requests, [{"username": "test-user", "password": " test-only "}])
            finally:
                browser.close()


if __name__ == "__main__":
    unittest.main()
