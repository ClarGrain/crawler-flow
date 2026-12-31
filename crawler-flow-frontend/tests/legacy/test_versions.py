"""Version page handles API failures without showing empty or successful states."""
import os
import unittest
from pathlib import Path
from urllib.parse import urlsplit
from playwright.sync_api import expect, sync_playwright

STATIC = Path(__file__).resolve().parents[2] / 'public'
VERSION = dict(versionNo=1, remark='初始版本', createdBy='admin', xmlLength=40)
SUMMARY = dict(nodesFrom=1, nodesTo=2, edgesFrom=0, edgesTo=1,
               linesAdded=2, linesRemoved=0, sizeFrom=40, sizeTo=60,
               shapesFrom={}, shapesTo={})


class VersionsTest(unittest.TestCase):
    def setUp(self):
        pw = self.enterContext(sync_playwright())
        browser = pw.chromium.launch(executable_path=os.getenv('PLAYWRIGHT_EXECUTABLE_PATH'), channel=os.getenv('PLAYWRIGHT_CHANNEL'))
        self.addCleanup(browser.close)
        self.page = browser.new_page()
        self.page.set_default_timeout(8000)
        self.page.set_default_navigation_timeout(20000)
        self.responses = {'/crawler/versions': [VERSION], '/crawler/version/diff': SUMMARY,
                          '/crawler/version/rollback': {'ok': True, 'newVersion': 2}}
        self.calls = []
        self.alerts = []
        self.page.on('dialog', self.dialog)
        self.page.route('**/*', self.serve)

    def dialog(self, dialog):
        if dialog.type == 'alert':
            self.alerts.append(dialog.message)
        dialog.accept()

    def serve(self, route):
        path = urlsplit(route.request.url).path
        self.calls.append(path)
        if path in self.responses:
            response = self.responses[path]
            if response == 'network':
                return route.abort('failed')
            if response == 'html':
                return route.fulfill(content_type='text/html', body='<h1>登录页面</h1>')
            if isinstance(response, tuple):
                return route.fulfill(status=response[0], json=response[1])
            return route.fulfill(json=response)
        if path == '/auth/me':
            return route.fulfill(json={'role': 'admin'})
        if path == '/crawler/version':
            return route.fulfill(json={'xml': '<mxGraphModel/>'})
        if path == '/crawler/xml':
            return route.fulfill(body='<mxGraphModel/>')
        asset = STATIC / path.lstrip('/')
        if asset.is_file():
            return route.fulfill(path=asset)
        route.abort()

    def open(self, query='?id=flow'):
        self.page.goto('http://127.0.0.1/versions.html' + query, wait_until='networkidle')

    def test_list_failures_and_retry(self):
        for response, reason in [((404, {'message': '流程不存在'}), '404'),
                                 ((503, {'message': '服务不可用'}), '503'),
                                 ({'code': 0, 'message': '<img src=x onerror=alert(1)>拒绝访问'}, '拒绝访问'),
                                 ({'ok': False, 'message': '业务失败'}, '业务失败'),
                                 ({}, '格式'), ('html', 'JSON'), ('network', '网络')]:
            with self.subTest(response=response):
                self.responses['/crawler/versions'] = response
                self.open()
                body = self.page.locator('#body')
                expect(body).to_contain_text('加载失败')
                expect(body).to_contain_text(reason)
                expect(body).not_to_contain_text('暂无版本')
                expect(body.locator('img')).to_have_count(0)
                self.responses['/crawler/versions'] = []
                body.get_by_role('button', name='重试').click()
                expect(body).to_contain_text('暂无版本，保存一次流程后自动生成 v1')
        self.assertEqual(self.alerts, [])

    def test_missing_id_and_invalid_list_row(self):
        self.open('')
        expect(self.page.locator('#body')).to_contain_text('流程 ID')
        self.assertNotIn('/crawler/versions', self.calls)
        self.responses['/crawler/versions'] = [dict(VERSION, versionNo='<img src=x>')]
        self.open()
        expect(self.page.locator('#body')).to_contain_text('加载失败')
        expect(self.page.locator('#body img')).to_have_count(0)

    def test_list_and_summary_render_untrusted_text_inertly(self):
        payload = '<img src=x onerror=alert(1)>'
        self.responses['/crawler/versions'] = [dict(VERSION, remark=payload, createdBy=payload, xmlLength=payload)]
        self.responses['/crawler/version/diff'] = dict(SUMMARY, shapesFrom={payload: 1})
        self.open()
        body = self.page.locator('#body')
        expect(body).to_contain_text(payload)
        expect(body.locator('img')).to_have_count(0)
        self.page.get_by_text('与当前对比', exact=True).click()
        expect(self.page.locator('#diff-body')).to_contain_text(payload)
        expect(self.page.locator('#diff-body img')).to_have_count(0)
        self.assertEqual(self.alerts, [])

    def test_comparison_failure_retry_and_safe_summary(self):
        for response in [(500, {'message': '对比服务失败'}), {'code': 0, 'message': '版本已删除'}, {},
                         dict(SUMMARY, nodesFrom='<img src=x>'), 'html', 'network']:
            with self.subTest(response=response):
                self.responses['/crawler/version/diff'] = response
                self.open()
                self.page.get_by_text('与当前对比', exact=True).click()
                summary = self.page.locator('#diff-body')
                expect(summary).to_contain_text('对比失败')
                expect(summary).not_to_contain_text('undefined')
                expect(summary.locator('img')).to_have_count(0)
                self.responses['/crawler/version/diff'] = SUMMARY
                summary.get_by_role('button', name='重试').click()
                expect(summary).to_contain_text('1 → 2')

    def test_rollback_failure_never_reports_success_and_can_retry(self):
        for response in [(500, {'ok': True, 'newVersion': 2}), {'ok': False, 'message': '<img src=x>版本已删除'},
                         {'ok': True}, {}, 'html', 'network']:
            with self.subTest(response=response):
                self.responses['/crawler/version/rollback'] = response
                self.open()
                previous = self.calls.count('/crawler/versions')
                self.page.get_by_text('回滚到此版', exact=True).click()
                self.page.locator('.cf-editor-dialog').get_by_role('button',name='确认').click()
                status = self.page.locator('#version-status')
                expect(status).to_contain_text('回滚失败')
                expect(status).not_to_contain_text('undefined')
                expect(status.locator('img')).to_have_count(0)
                self.assertEqual(previous, self.calls.count('/crawler/versions'))
                self.responses['/crawler/version/rollback'] = {'ok': True, 'newVersion': 2}
                status.get_by_role('button', name='重试').click()
                self.page.locator('.cf-editor-dialog').get_by_role('button',name='确认').click()
                expect(status).not_to_be_visible()
                expect(self.page.locator('.cf-editor-dialog')).to_contain_text('已回滚到 v1，记为新版本 v2')
                self.page.locator('.cf-editor-dialog').get_by_role('button',name='知道了').click()
        self.assertEqual(self.alerts, [])


if __name__ == '__main__':
    unittest.main()
