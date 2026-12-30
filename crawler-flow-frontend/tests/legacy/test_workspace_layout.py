"""Browser regression checks for shared styles, dashboard and navigation. No live server."""
import os
import re
import unittest
from pathlib import Path
from urllib.parse import urlsplit

from playwright.sync_api import expect, sync_playwright

STATIC = Path(__file__).resolve().parents[2] / 'public'


class WorkspaceLayoutTest(unittest.TestCase):
    def test_shared_theme_has_one_cache_version(self):
        self.assertTrue((STATIC / 'resources/orbit.svg').is_file())
        styles = set()
        for page in STATIC.glob('*.html'):
            matches = re.findall(r'href="(css/modern\.css[^"]*)"', page.read_text())
            self.assertEqual(len(matches), 1, page.name)
            self.assertIn('rel="icon" type="image/svg+xml" href="resources/orbit.svg"', page.read_text(), page.name)
            styles.update(matches)
        self.assertEqual(len(styles), 1)
        self.assertRegex(styles.pop(), r'\?v=.+')

    def test_dashboard_layout_and_sidebar(self):
        trend = [dict(date=f'2026-12-{day}', total=0, success=0, failed=0) for day in range(22, 29)]
        trend[-2].update(total=6, success=3, failed=3)
        trend[-1].update(total=3, success=3)
        run = dict(id='run', flowName='每日菜价', status='SUCCESS', startTime='2026-12-28 15:20:00',
                   triggerType='MANUAL', durationMs=2134, outputCount=134)
        stats = dict(flowTotal=2, flowEnabled=1, dataSourceTotal=1, todayTotal=3, todaySuccessRate=1,
                     last7Days=trend, recentExecutions=[run], alerts=dict(openCount=0, todayCount=0),
                     failureTopFlows=[dict(flowName='每日菜价', failedCount=3)])

        def serve(route):
            url = urlsplit(route.request.url)
            if url.path == '/dashboard/stats':
                return route.fulfill(json={'code': 1, 'data': stats})
            if url.path == '/auth/me':
                return route.fulfill(json={'authEnabled': False})
            if url.path == '/crawler/executions/stats' and url.query == 'days=7':
                return route.fulfill(json={'code': 1, 'data': dict(total=9, successRate=.6667,
                                                                    avgDurationMs=3100, outputTotal=402)})
            if url.path == '/embed':
                return route.fulfill(content_type='text/html', body='<iframe src="http://127.0.0.1/dashboard.html"></iframe>')
            if url.path == '/auth/users':
                return route.fulfill(json=[dict(username='long-name-' * 10, role='viewer', enabled='1')])
            if url.path == '/selector-health/flows':
                return route.fulfill(json={'data': []})
            if url.path == '/selector-health/history':
                item = dict(status='OK', flowName='每日采集', selector='.news-item > a.title ' * 5,
                            matchCount=22, message='选择器匹配正常，' * 14, createDate='2026-12-28 15:20:00')
                return route.fulfill(json={'content': [item], 'totalElements': 1})
            if url.path == '/datasource/list':
                return route.fulfill(json={'content': [dict(id='test', name='示例数据源',
                                                            driverClassName='database.driver.' * 6)], 'totalElements': 1})
            if url.path == '/css/modern.css' and not url.query:
                # Simulate a browser retaining the previous release's pre-dashboard stylesheet.
                return route.fulfill(content_type='text/css', body='.gf-card{background:white}')
            asset = STATIC / (url.path.lstrip('/') or 'legacy-index.html')
            if asset.is_file():
                return route.fulfill(path=asset)
            return route.fulfill(json={})

        with sync_playwright() as p:
            browser = p.chromium.launch(executable_path=os.getenv('PLAYWRIGHT_EXECUTABLE_PATH'), channel=os.getenv('PLAYWRIGHT_CHANNEL'))
            try:
                page = browser.new_page(reduced_motion='reduce', viewport={'width': 1069, 'height': 1020})
                page.set_default_timeout(15000)
                page.route('**/*', serve)
                page.goto('http://127.0.0.1/', wait_until='networkidle')
                frame = page.frame_locator('.layui-show iframe')
                row = frame.locator('#gf-recent tr').first
                expect(row.get_by_text('每日菜价')).to_be_visible()
                with self.subTest('orbit'):
                    expect(frame.locator('#gf-output-total')).to_have_text('402')
                    expect(frame.locator('#gf-rate')).to_have_text('66.7%')
                    expect(frame.locator('#gf-stats-error')).to_be_hidden()
                    expect(frame.locator('canvas[data-orbit]')).to_be_in_viewport()
                    toggle = frame.locator('[data-orbit-toggle]')
                    expect(toggle).to_have_text('播放动效')
                    toggle.click()
                    expect(toggle).to_have_text('暂停动效')
                    toggle.click()
                    expect(toggle).to_have_text('播放动效')
                with self.subTest('auth disabled'):
                    expect(page.locator('#gf-current-user')).to_have_text('鉴权已关闭')
                    expect(page.locator('#gf-logout')).to_be_hidden()
                with self.subTest('chart'):
                    bar = frame.locator('.gf-bar-success').first
                    self.assertNotEqual(bar.evaluate("e => getComputedStyle(e).fill"), 'rgb(0, 0, 0)')
                    self.assertNotEqual(bar.evaluate("e => getComputedStyle(e).fill"),
                                        frame.locator('.gf-bar-fail').first.evaluate("e => getComputedStyle(e).fill"))
                with self.subTest('table'):
                    self.assertGreaterEqual(row.bounding_box()['height'], 42)
                    self.assertTrue(row.evaluate('r => r.offsetWidth >= r.closest(".gf-table-wrap").clientWidth - 2'))
                    expect(row.get_by_role('button', name='查看结果')).to_be_in_viewport()
                with self.subTest('collapse'):
                    page.locator('#gf-side-toggle').click()
                    page.wait_for_function("document.querySelector('.layui-side').offsetWidth < 90", timeout=2000)
                    page.locator('#gf-side-toggle').click()
                    page.wait_for_function("document.querySelector('.layui-side').offsetWidth > 180", timeout=2000)
                page.set_viewport_size({'width': 390, 'height': 844})
                expect(frame.locator('#gf-recent button[data-result-id]')).to_be_visible()
                wrap = frame.locator('#gf-recent').locator('xpath=../..')
                expect(wrap).to_have_class('gf-table-wrap')
                self.assertTrue(wrap.evaluate('e => e.scrollWidth <= e.clientWidth + 1'))
                page.goto('http://127.0.0.1/users.html', wait_until='networkidle')
                expect(page.locator('td[data-label="用户"]')).to_contain_text('long-name-')
                expect(page.get_by_text('重置密码')).to_be_in_viewport()
                self.assertTrue(page.locator('.gf-table-wrap').evaluate('e => e.scrollWidth <= e.clientWidth + 1'))
                page.goto('http://127.0.0.1/datasources.html', wait_until='networkidle')
                expect(page.get_by_text('示例数据源')).to_be_visible()
                expect(page.locator('.btn-edit')).to_be_in_viewport()
                self.assertTrue(page.locator('.layui-table-main').evaluate('e => e.scrollWidth <= e.clientWidth + 1'))
                page.goto('http://127.0.0.1/selector-health.html', wait_until='networkidle')
                expect(page.locator('.gf-health-msg')).to_have_count(1)
                for width in (390, 841, 1360):
                    page.set_viewport_size({'width': width, 'height': 900})
                    self.assertTrue(page.locator('.gf-table-wrap').last.evaluate(
                        'e => e.scrollWidth <= e.clientWidth + 1'), width)
                with self.subTest('embedded dashboard'):
                    page.goto('http://localhost/embed')
                    expect(page.frame_locator('iframe').locator('#gf-output-total')).to_have_text('402')
            finally:
                browser.close()


if __name__ == '__main__':
    unittest.main()
