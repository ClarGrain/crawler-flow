"""Offline user journeys for permissions, AI plan, selector repair, monitoring and deletion preview."""
import json
import os
import unittest
from pathlib import Path
from urllib.parse import urlsplit, parse_qs

from playwright.sync_api import sync_playwright, expect

STATIC = Path(__file__).resolve().parents[2] / 'public'
URL = 'http://127.0.0.1/'


class OperationsComplete(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.pw = sync_playwright().start()
        cls.browser = cls.pw.chromium.launch(executable_path=os.getenv('PLAYWRIGHT_EXECUTABLE_PATH'), channel=os.getenv('PLAYWRIGHT_CHANNEL'))
        cls.book = json.loads((Path(__file__).resolve().parents[3]/'docs/templates/10-图书目录采集.json').read_text())

    @classmethod
    def tearDownClass(cls):
        cls.browser.close()
        cls.pw.stop()

    def setUp(self):
        self.page = self.browser.new_page(reduced_motion='reduce')
        self.page.set_default_timeout(12000)
        self.addCleanup(self.page.close)
        self.writes = []
        self.errors = []
        self.page.on('pageerror',lambda err: self.errors.append(str(err)))
        self.page.route('**/*',self.mock)

    def mock(self,route):
        request = route.request
        url = urlsplit(request.url)
        path = url.path
        self.assertEqual(url.hostname,'127.0.0.1')
        asset = STATIC / path.lstrip('/')
        if asset.is_file():
            return route.fulfill(path=asset)
        if request.method == 'POST':
            self.writes.append((path,request.post_data))
        if path == '/auth/me':
            return route.fulfill(json={'role':'admin','username':'demo'})
        if path == '/auth/users':
            return route.fulfill(json=[])
        if path == '/crawler/other':
            return route.fulfill(json=[{'id':'flow','name':'图书'}])
        data = {
            '/ai/config':{'enabled': False},
            '/ai/generate-flow':self.book,
            '/ai/selector-repair':{'candidates':[{'selector':'.new','matchCount':1}]},
            '/crawler/selector/test':{'count':1},
            '/crawler/editor/revision':{'xml': self.book['xml'],'revision':'initial'},
            '/crawler/editor/save':{'id':'flow','conflict':False},
            '/ai/flows/create':{'id':'created','applied':['自动验收']},
            '/crawler/workspace/monitor':{'heapUsed':1048576,'heapMax':2097152,'now':1000,'uptime':5000},
            '/crawler/workspace/monitor/series':[{'sampled':1000,'cpu':20,'heap':40}],
            '/crawler/workspace/insights':{'days':[{'date':'2026-12-28','rows':8,'quality':89}],
                'flows':[{'id':'flow','name':'图书','rows':8,'quality':89,'last':'run'}]},
            '/crawler/workspace/trash':[{'id':'x','name':'示例','deleted_at':12}],
            '/crawler/workspace/purge-preview':dict(id='x',name='示例',deleted_at=12,versions=3,checkpoints=1,runs=4,outputs=12),
            '/auth/users/permissions':[dict(role=r,allowed=['export'],defaults=[],grants=[]) for r in ['editor','operator','viewer']]
        }.get(path,{})
        route.fulfill(json={'code':1,'data':data})

    def visit(self,page):
        self.page.goto(URL+page+'.html',wait_until='networkidle')
        self.assertEqual(self.errors,[])

    def test_matrix_stays_within_role_limit(self):
        self.visit('users')
        self.page.locator('#matrix-open').click()
        expect(self.page.locator('[name=viewer][value=run]')).to_be_disabled()
        self.page.locator('[name=viewer][value=export]').check()
        self.page.locator('#matrix-save').click()
        expect(self.page.locator('#op-msg')).to_contain_text('权限已保存')
        self.assertEqual(json.loads(self.writes[-1][1])['viewer'],['export'])

    def test_ai_plan_requires_confirmation(self):
        self.visit('ai')
        self.page.locator('#gen-description').fill('采集图书，至少 20 行，价格变化超过 10% 时通知我')
        self.page.locator('#gen-run').click()
        self.page.locator('#gen-plan').click()
        expect(self.page.locator('[name=minimum]')).to_have_value('20')
        self.assertFalse(any(p=='/ai/flows/create' for p,_ in self.writes))
        self.page.locator('dialog [name=flowTitle]').fill('测试图书')
        self.page.get_by_role('button',name='确认创建').click()
        expect(self.page.locator('dialog a')).to_have_attribute('href','editor.html?id=created')
        payload=json.loads(self.writes[-1][1])
        self.assertEqual((payload['name'],payload['changePercent'],payload['minimum']),('测试图书',10,20))
        self.assertFalse(any(p=='/crawler/start' for p,_ in self.writes))

    def test_selector_repair_uses_revision(self):
        self.visit('ai')
        self.page.on('dialog',lambda dialog: dialog.accept())
        self.page.locator('#sel-html').fill('<a class="new">数据</a>')
        self.page.locator('#sel-selector').fill('article.product_pod h3 a')
        self.page.locator('#sel-run').click()
        self.page.get_by_role('button',name='应用到流程').first.click()
        self.page.get_by_role('button',name='保存修复版本').click()
        expect(self.page.locator('dialog a')).to_have_attribute('href','editor.html?id=flow')
        body=json.loads(self.writes[-1][1])
        self.assertEqual(body['revision'],'initial')
        self.assertIn('.new',body['xml'])
        self.assertIn('.price_color',body['xml'])

    def test_monitor_and_dashboard_drilldown(self):
        self.visit('monitor')
        expect(self.page.locator('.op-bars button')).to_have_count(1)
        self.page.locator('#insights select').select_option('heap')
        expect(self.page.locator('.op-readout')).to_contain_text('40')
        self.visit('dashboard')
        self.page.locator('#insights select').select_option('quality')
        expect(self.page.locator('.op-score')).to_have_text('89 分')
        with self.page.expect_request('**/insights?days=7&flowId=flow'):
            self.page.locator('.op-rank button').click()
        self.assertEqual(self.errors,[])

    def test_permanent_delete_requires_exact_name(self):
        self.visit('trash')
        self.page.get_by_role('button',name='永久清除').click()
        confirm=self.page.locator('dialog [type=submit]')
        self.page.locator('dialog input').fill('示例1')
        expect(confirm).to_be_disabled()
        self.assertEqual(self.writes,[])
        self.page.locator('dialog input').fill('示例')
        confirm.click()
        expect(self.page.locator('dialog')).to_have_count(0)
        self.assertEqual(parse_qs(self.writes[-1][1])['name'],['示例'])


if __name__=='__main__':
    unittest.main()
