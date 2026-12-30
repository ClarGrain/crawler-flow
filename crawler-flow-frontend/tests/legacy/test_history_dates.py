"""History date filters use local assets and mocked HTTP, without a database."""
import os
import unittest
from pathlib import Path
from urllib.parse import parse_qs, urlsplit
from playwright.sync_api import expect, sync_playwright


class HistoryDatesTest(unittest.TestCase):
    def setUp(self):
        playwright = self.enterContext(sync_playwright())
        browser = playwright.chromium.launch(executable_path=os.getenv('PLAYWRIGHT_EXECUTABLE_PATH'), channel=os.getenv('PLAYWRIGHT_CHANNEL'))
        self.addCleanup(browser.close)
        self.page = browser.new_page()
        self.calls = []
        self.error = None
        self.total = 0
        self.page.route('**/*', self.route)

    def route(self, route):
        url = urlsplit(route.request.url)
        if url.path == '/crawler/executions':
            self.calls.append(parse_qs(url.query))
            if self.error:
                return route.fulfill(status=400, json={'code': 0, 'message': self.error})
            if self.total and self.calls[-1]['page'] == ['2']:
                return route.fulfill(status=503, json={'code': 0, 'message': '服务暂不可用'})
            return route.fulfill(json={'content': [], 'totalElements': self.total})
        if url.path.startswith('/crawler/'):
            return route.fulfill(json={'code': 1, 'data': {}})
        asset = Path(__file__).resolve().parents[2] / 'public' / url.path.lstrip('/')
        if asset.is_file():
            return route.fulfill(path=asset)
        route.abort()

    def test_invalid_url_date_is_reported_without_silently_removing_filter(self):
        for value in ('bad', '2026-02-29', '10000-01-01'):
            self.page.goto('http://127.0.0.1/history.html?from=' + value)
            expect(self.page.get_by_role('alert')).to_contain_text('from')
            expect(self.page.get_by_role('alert')).to_contain_text('YYYY-MM-DD')
            expect(self.page.locator('#history-body')).not_to_contain_text('暂无运行记录')
            self.assertEqual([], self.calls)
            self.assertIn('from=' + value, self.page.url)

    def test_reverse_range_then_correct_and_reset(self):
        self.page.goto('http://127.0.0.1/history.html?from=2026-12-02&to=2026-12-01')
        expect(self.page.get_by_role('alert')).to_contain_text('不能晚于')
        self.assertEqual([], self.calls)
        self.page.locator('[name=to]').fill('2026-12-02')
        self.page.get_by_role('button', name='查询', exact=True).click()
        expect(self.page.locator('#history-total')).to_contain_text('共 0 条')
        self.assertEqual(['2026-12-02'], self.calls[-1]['to'])
        self.page.get_by_role('button', name='重置', exact=True).click()
        expect(self.page.locator('[name=from]')).to_have_value('')
        expect(self.page.get_by_role('alert')).to_be_hidden()
        expect(self.page).to_have_url('http://127.0.0.1/history.html')

    def test_server_message_is_shown_and_escaped(self):
        self.error = 'to 日期无效，请使用 YYYY-MM-DD <img src=x onerror=alert(1)>'
        self.page.goto('http://127.0.0.1/history.html?to=2026-12-01')
        expect(self.page.locator('#history-body')).to_contain_text(self.error)
        expect(self.page.locator('#history-body img')).to_have_count(0)
        expect(self.page.locator('#history-body')).not_to_contain_text('暂无运行记录')
        expect(self.page.locator('#history-next')).to_be_disabled()

    def test_valid_same_day_and_other_filters_are_preserved(self):
        self.page.goto('http://127.0.0.1/history.html?from=2024-02-29&to=2024-02-29&keyword=%E9%87%87%E9%9B%86&status=FAILED&triggerType=MANUAL&failureCategory=NETWORK')
        expect(self.page.locator('#history-total')).to_contain_text('共 0 条')
        self.assertEqual({'page': ['1'], 'limit': ['20'], 'from': ['2024-02-29'], 'to': ['2024-02-29'], 'keyword': ['采集'], 'status': ['FAILED'], 'triggerType': ['MANUAL'], 'failureCategory': ['NETWORK']}, self.calls[-1])

    def test_previous_page_stays_available_after_a_failed_request(self):
        self.total = 21
        self.page.goto('http://127.0.0.1/history.html?status=FAILED&from=2024-02-29')
        expect(self.page.locator('#history-total')).to_contain_text('第 1 页')
        self.page.locator('#history-next').click()
        expect(self.page.get_by_role('alert')).to_contain_text('服务暂不可用')
        expect(self.page.locator('#history-prev')).to_be_enabled()
        self.page.locator('#history-prev').click()
        expect(self.page.locator('#history-total')).to_contain_text('第 1 页')
        expect(self.page.get_by_role('alert')).not_to_be_visible()
        self.assertEqual(self.calls[-1], self.calls[0])
        self.assertEqual(len(self.calls), 3)

    def test_existing_numeric_constraints_still_block_negative_values(self):
        self.page.goto('http://127.0.0.1/history.html')
        expect(self.page.locator('#history-total')).to_contain_text('共 0 条')
        self.page.locator('[name=minDuration]').fill('-1')
        count = len(self.calls)
        self.page.get_by_role('button', name='查询', exact=True).click()
        self.assertFalse(self.page.locator('#gf-history-filters').evaluate('(form) => form.checkValidity()'))
        self.assertEqual(count, len(self.calls))
