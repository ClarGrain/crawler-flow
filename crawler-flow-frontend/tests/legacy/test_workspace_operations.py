"""Local-only regressions for workspace actions and role-aware navigation."""
import os
import unittest
from pathlib import Path
from urllib.parse import urlsplit

from playwright.sync_api import expect, sync_playwright

STATIC = Path(__file__).resolve().parents[2] / 'public'


class WorkspaceOperationsTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.pw = sync_playwright().start()
        cls.browser = cls.pw.chromium.launch(executable_path=os.getenv('PLAYWRIGHT_EXECUTABLE_PATH'), channel=os.getenv('PLAYWRIGHT_CHANNEL'))

    @classmethod
    def tearDownClass(cls):
        cls.browser.close()
        cls.pw.stop()

    def setUp(self):
        self.role = 'viewer'
        self.page = self.browser.new_page(reduced_motion='reduce')
        self.addCleanup(self.page.close)
        self.page.route('**/*', self.serve)
        self.page.set_default_timeout(15000)

    def serve(self, route):
        path = urlsplit(route.request.url).path
        if path == '/crawler/list':
            return route.fulfill(json=dict(content=[dict(id='one', name='试验', enabled='0', cron='0 0 9 * * ?')],
                                           totalElements=1))
        if path == '/crawler/start':
            return route.fulfill(status=400, json=dict(code=0, message='调度器不可用'))
        if path == '/auth/me':
            return route.fulfill(json=dict(role=self.role, username='demo'))
        asset = STATIC / (path.lstrip('/') or 'legacy-index.html')
        if asset.is_file():
            return route.fulfill(path=asset)
        return route.fulfill(json=dict(code=1, data={}))

    def test_failed_schedule_restores_switch(self):
        self.role = 'editor'
        self.page.goto('http://127.0.0.1/crawlerList.html')
        switch = self.page.locator('.layui-table-main .layui-form-switch')
        with self.page.expect_response(lambda r: urlsplit(r.url).path == '/crawler/start'):
            switch.click()
        expect(self.page.locator('.layui-layer-msg')).to_contain_text('调度器不可用', timeout=2300)
        expect(self.page.locator('.layui-table-main input[name=switch]')).not_to_be_checked()

    def test_viewer_menu_and_search_hide_admin_pages(self):
        self.page.goto('http://127.0.0.1/')
        expect(self.page.locator('#gf-current-user')).to_contain_text('demo')
        expect(self.page.locator('.menu-list [title="用户管理"]')).to_be_hidden()
        self.page.locator('#gf-search-open').click()
        self.page.locator('#gf-find input').fill('用户管理')
        expect(self.page.locator('.gf-find-list button')).to_have_count(0)

    def test_logout_clears_editor_drafts_after_frame_unload(self):
        self.role = 'editor'
        self.page.on('dialog', lambda dialog: dialog.accept())
        self.page.goto('http://127.0.0.1/')
        self.page.locator('.menu-list [title="爬虫列表"]').click()
        frame = self.page.frame_locator('.layui-show iframe')
        frame.locator('a[href="editor.html"]').click()
        # The iframe navigates before authenticated draft initialization completes.
        expect(frame.locator('#gf-editor-save-state')).to_be_visible()
        expect(frame.locator('.main-container')).not_to_have_attribute('aria-busy', 'true')
        frame.locator('input[name="flowName"]').fill('退出前的草稿')
        expect(frame.locator('#gf-editor-save-state')).to_have_text('有未保存修改')
        self.page.wait_for_function("Object.keys(sessionStorage).some(k => k.startsWith('gf-editor-draft:') && sessionStorage[k].includes('退出前的草稿'))")
        self.page.locator('#gf-logout').click()
        self.page.locator('.cf-editor-dialog').get_by_role('button',name='取消').click()
        expect(frame.locator('input[name="flowName"]')).to_have_value('退出前的草稿')
        self.page.locator('#gf-logout').click()
        self.page.locator('.cf-editor-dialog').get_by_role('button',name='确认').click()
        self.page.wait_for_url('**/login.html')
        self.assertEqual(self.page.evaluate("Object.keys(sessionStorage).filter(k => k.startsWith('gf-editor-draft:'))"), [])


if __name__ == '__main__':
    unittest.main()
