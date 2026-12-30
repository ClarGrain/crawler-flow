"""Offline regression checks for paused history filters and live drawer controls."""
import os
import unittest
from pathlib import Path
from urllib.parse import parse_qs, urlsplit
from playwright.sync_api import sync_playwright, expect


class PauseConsistencyTest(unittest.TestCase):
    def setUp(self):
        playwright = self.enterContext(sync_playwright())
        browser = playwright.chromium.launch(executable_path=os.getenv('PLAYWRIGHT_EXECUTABLE_PATH'), channel=os.getenv('PLAYWRIGHT_CHANNEL'))
        self.addCleanup(browser.close)
        self.page = browser.new_page()
        self.state = 'PAUSED'
        self.filters = []
        self.page.route('**/*', self.route)
        self.page.goto('http://127.0.0.1/history.html')

    def route(self, route):
        url = urlsplit(route.request.url)
        if url.path == '/auth/me':
            route.fulfill(json=dict(role='admin'))
        elif url.path == '/crawler/executions/tasks':
            route.fulfill(json=dict(code=1, data=dict(items=[dict(executionId='paused', flowName='暂停一致性', state=self.state, queuedAt=0)], active=1, queued=0, maxConcurrent=1, queueCapacity=4)))
        elif url.path.startswith('/crawler/executions'):
            record = dict(id='paused', flowName='暂停一致性', status=self.state, outputCount=0)
            if url.path == '/crawler/executions':
                status = parse_qs(url.query).get('status', [''])[0]
                self.filters.append(status)
                route.fulfill(json=dict(content=[record] if not status or status == self.state else [], totalElements=1))
            elif url.path.endswith('/unpause'):
                self.state = 'RUNNING'
                route.fulfill(json=dict(code=1, data=True))
            elif url.path.endswith('/pause'):
                self.state = 'PAUSED'
                route.fulfill(json=dict(code=1, data=True))
            elif url.path.endswith('/cancel'):
                self.state = 'CANCELLED'
                route.fulfill(json=dict(code=1, data=True))
            elif url.path.endswith('/stats'):
                route.fulfill(json={})
            else:
                route.fulfill(json=dict(code=1, data=record))
        else:
            asset = Path(__file__).resolve().parents[2] / 'public' / url.path.lstrip('/')
            if asset.is_file():
                route.fulfill(path=asset)
            else:
                route.abort()

    def test_pause_filter_and_drawer_follow_resume_pause_cancel(self):
        self.page.on('dialog', lambda dialog: dialog.accept())
        status = self.page.get_by_role('combobox', name='执行状态')
        status.select_option('PAUSED')
        self.page.locator('#gf-history-filters button[type="submit"]').click()
        expect(self.page.locator('tr[data-id="paused"]')).to_contain_text('已暂停')
        self.assertEqual('PAUSED', self.filters[-1])
        self.page.get_by_role('button', name='详情', exact=True).click()
        drawer = self.page.locator('#gf-drawer')
        expect(drawer.locator('[data-task-action="unpause"]')).to_be_visible()
        expect(drawer.locator('[data-task-action="pause"]')).to_have_count(0)
        drawer.locator('[data-task-action="unpause"]').click()
        expect(drawer.locator('[data-task-action="pause"]')).to_be_visible()
        expect(self.page.locator('tr[data-id="paused"]')).to_have_count(0)
        drawer.locator('[data-task-action="pause"]').click()
        expect(drawer.locator('[data-task-action="unpause"]')).to_be_visible()
        drawer.locator('[data-task-action="cancel"]').click()
        expect(drawer).to_contain_text('已取消')
        expect(drawer.locator('[data-task-action]')).to_have_count(0)

    def test_task_center_controls_follow_pause_and_cancellation(self):
        self.page.goto('http://127.0.0.1/tasks.html')
        row = self.page.locator('tr[data-execution-id="paused"]')
        expect(row).to_contain_text('已暂停')
        row.get_by_role('button', name='恢复', exact=True).click()
        expect(row).to_contain_text('运行中')
        row.get_by_role('button', name='暂停', exact=True).click()
        expect(row).to_contain_text('已暂停')
        row.get_by_role('button', name='取消', exact=True).click()
        expect(row).to_contain_text('已取消')
        for action in ('暂停', '恢复', '取消'):
            expect(row.get_by_role('button', name=action, exact=True)).to_have_count(0)

    def test_open_drawer_refreshes_external_state_change(self):
        self.page.get_by_role('button', name='详情', exact=True).click()
        drawer = self.page.locator('#gf-drawer')
        expect(drawer).to_contain_text('已暂停')
        self.state = 'RUNNING'
        expect(drawer.locator('[data-task-action="pause"]')).to_be_visible(timeout=7000)
        self.state = 'CANCELLED'
        expect(drawer).to_contain_text('已取消', timeout=7000)
        expect(drawer.locator('[data-task-action]')).to_have_count(0)


if __name__ == '__main__':
    unittest.main()
