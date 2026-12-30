"""Exercise request log entry points with offline, untrusted response samples."""
import os
import unittest
from pathlib import Path
from urllib.parse import urlsplit, parse_qs
from playwright.sync_api import sync_playwright, expect

STATIC = Path(__file__).resolve().parents[2] / 'public'


class RequestLogTest(unittest.TestCase):
    def setUp(self):
        pw = self.enterContext(sync_playwright())
        browser = pw.chromium.launch(executable_path=os.getenv('PLAYWRIGHT_EXECUTABLE_PATH'), channel=os.getenv('PLAYWRIGHT_CHANNEL'))
        self.addCleanup(browser.close)
        self.page = browser.new_page()
        self.page.set_default_timeout(8000)
        self.page.route('**/*', self.serve)
        self.permitted = True
        self.queries = []
        self.error = False
        self.dialog = self.page.get_by_role('dialog', name='请求日志')

    def serve(self, route):
        url = urlsplit(route.request.url)
        path = url.path
        if path == '/auth/me':
            return route.fulfill(json={'role': 'operator', 'permissions': ['trace'] if self.permitted else []})
        if path.startswith('/crawler/executions'):
            run = dict(id='recent', flowName='图书', status='SUCCESS', outputCount=0)
            if path == '/crawler/executions':
                return route.fulfill(json={'content': [run, dict(run, id='old')], 'totalElements': 2})
            data = dict(run, id=path.split('/')[3])
            if path.endswith('/outputs'):
                data = {'rows': [], 'total': 0}
            if '/requests' in path:
                self.queries.append(path)
                if self.error:
                    return route.fulfill(status=503, json={})
                row = dict(id='first', method='GET', url='https://example.com/', nodeName='浏览器渲染',
                           statusCode=200, success=True, attempt=1, durationMs=17, nodeShape='render')
                if path.endswith('/requests'):
                    if '/old/' in path:
                        data = {'rows': [], 'total': 0}
                    else:
                        second = parse_qs(url.query).get('page') == ['2']
                        data = {'rows': [dict(row, id='second', attempt=2) if second else row], 'total': 21}
                elif path.endswith('/first'):
                    data = dict(row, responseBody='<img src=x onerror=alert(1)>图书', bodyTruncated=True)
                else:
                    data = dict(row, attempt=2, responseBody='{"value":42,"token":"[REDACTED]"}')
            return route.fulfill(json={'code': 1, 'data': data})
        asset = STATIC / path.lstrip('/')
        if asset.is_file():
            return route.fulfill(path=asset)
        route.abort()

    def test_history_and_results_display_only_inert_content(self):
        page = self.page
        page.goto('http://127.0.0.1/history.html')
        row = page.locator('tr[data-id="recent"]')
        row.get_by_role('button', name='请求日志').click()
        expect(self.dialog.locator('pre')).to_contain_text('<img src=x')
        expect(self.dialog.locator('img')).to_have_count(0)
        expect(self.dialog).to_contain_text('已截断')
        self.dialog.get_by_role('button', name='下一页').click()
        self.dialog.get_by_role('button', name='格式化 JSON').click()
        expect(self.dialog.locator('pre')).to_contain_text('"value": 42')
        page.keyboard.press('Escape')
        expect(self.dialog).not_to_be_visible()
        page.set_viewport_size({'width': 390, 'height': 800})
        row.get_by_role('button', name='查看结果').click()
        result = page.get_by_role('dialog', name='执行结果')
        result.get_by_role('button', name='请求日志').click()
        expect(self.dialog.locator('pre')).to_contain_text('图书')
        self.assertTrue(self.dialog.evaluate('e => e.scrollWidth <= e.clientWidth + 1'))
        self.dialog.get_by_role('button', name='关闭请求日志').click()
        expect(result).to_be_visible()

    def test_access_empty_history_and_retry(self):
        page = self.page
        self.permitted = False
        page.goto('http://127.0.0.1/history.html', wait_until='networkidle')
        expect(page.locator('tr[data-id="recent"] [data-request-log]')).not_to_be_visible()
        self.assertEqual(self.queries, [])
        self.permitted = True
        self.error = True
        page.reload()
        page.locator('tr[data-id="old"]').get_by_role('button', name='详情').click()
        page.locator('#gf-drawer').get_by_role('button', name='请求日志').click()
        expect(self.dialog).to_contain_text('503')
        self.error = False
        self.dialog.get_by_role('button', name='重试').click()
        expect(self.dialog).to_contain_text('历史运行不会补录')
