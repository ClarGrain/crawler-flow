"""Local assets and mock responses only, no running tasks or credentials."""
import os
import unittest
from pathlib import Path
from urllib.parse import urlsplit

from playwright.sync_api import expect, sync_playwright


class FlowListLayoutTest(unittest.TestCase):
    def test_compact_list_and_all_actions(self):
        self.check_layout(841)

    def test_phone_layout(self):
        self.check_layout(390)

    def check_layout(self, width):
        static = Path(__file__).resolve().parents[2] / 'public'
        requests = []
        row = dict(id='test-flow', name='北京新发地每日蔬菜价格采集', enabled='0', cron='0 0 9 * * ?',
                   createDate='2026-12-26 14:20:00', lastExecuteTime='2026-12-28 14:35:50',
                   nextExecuteTime='2026-12-29 09:00:00', executeCount=15)
        def route(r):
            path = urlsplit(r.request.url).path
            if path == '/crawler/list':
                return r.fulfill(json={'content': [row], 'totalElements': 1})
            if path in ['/crawler/param-schema', '/crawler/run-history']:
                return r.fulfill(json={'code': 1, 'data': []})
            asset = static / path.lstrip('/')
            if asset.is_file():
                return r.fulfill(path=asset)
            requests.append(path)
            return r.fulfill(status=200, body='')
        with sync_playwright() as p:
            browser = p.chromium.launch(executable_path=os.getenv('PLAYWRIGHT_EXECUTABLE_PATH'), channel=os.getenv('PLAYWRIGHT_CHANNEL'))
            try:
                page = browser.new_page(viewport={'width': width, 'height': 1026})
                page.route('**/*', route)
                page.goto('http://127.0.0.1/crawlerList.html', wait_until='networkidle')
                table = page.locator('.layui-table-main')
                expect(table.get_by_text(row['name'], exact=True)).to_be_visible()
                text = table.inner_text()
                self.assertNotIn("$(document)", text)
                self.assertNotIn('window.parent', text)
                self.assertTrue(table.evaluate('(e) => e.scrollWidth <= e.clientWidth + 1'))
                if width > 680:
                    self.assertTrue(table.locator('tr').first.evaluate('(e) => e.getBoundingClientRect().height < 130'))
                self.assertTrue(page.locator('body').evaluate('(e) => e.scrollWidth <= window.innerWidth'))
                expect(page.locator('.layui-table-page')).to_be_visible()
                if width < 680:
                    self.assertTrue(page.locator('.layui-table-page').evaluate('(e) => e.scrollWidth <= e.clientWidth + 1'))
                expect(table.get_by_role('button', name='最近结果')).to_be_visible()
                expect(table.get_by_text('手动运行', exact=True)).to_be_visible()
                self.assertIn('2026-12-26', text)
                self.assertIn('2026-12-28', text)
                self.assertIn('2026-12-29', text)
                self.assertIn('15', text)
                table.get_by_role('button', name='更多操作').click()
                menu = page.get_by_role('menu', name='流程操作')
                expect(menu).to_be_visible()
                for label in ['参数运行', '复制', '导出', '版本', '删除']:
                    expect(menu.get_by_text(label, exact=True)).to_be_visible()
                menu.get_by_text('参数运行', exact=True).click()
                expect(page.get_by_text('参数化运行 / 小样本试跑', exact=True)).to_be_visible()
                self.assertTrue(page.locator('.layui-layer').evaluate('(e) => e.getBoundingClientRect().width <= window.innerWidth'))
                page.locator('#gf-pr-cancel').click()
                table.locator('.btn-edit-cron').click()
                self.assertTrue(page.locator('.layui-layer-iframe').evaluate('(e) => e.getBoundingClientRect().width <= window.innerWidth'))
                page.locator('.layui-layer-iframe .layui-layer-close').click()
                table.get_by_role('button', name='更多操作').click()
                # 关闭定时弹窗后，焦点滚动产生的事件可能晚于「更多」按钮的点击。
                page.locator('.layui-table-box').evaluate("box => box.dispatchEvent(new Event('scroll'))")
                expect(menu).to_be_visible()
                menu.get_by_text('版本', exact=True).click()
                page.wait_for_url('**/versions.html?id=test-flow&name=*')
                self.assertFalse(any('/run' in x or '/remove' in x or '/save' in x for x in requests))
            finally:
                browser.close()

if __name__ == '__main__':
    unittest.main()
