"""The field picker must preserve the source that produced the sample."""
import json
import os
import re
import unittest
from pathlib import Path
from urllib.parse import urlsplit
from xml.etree import ElementTree
from playwright.sync_api import sync_playwright, expect

STATIC = Path(__file__).resolve().parents[2] / 'public'
URL = 'https://example.com/list'
HTML = '<article><h3>甲</h3></article><article><h3>乙</h3></article>'


class SamplingModeTest(unittest.TestCase):
    def setUp(self):
        pw = sync_playwright().start()
        self.addCleanup(pw.stop)
        browser = pw.chromium.launch(executable_path=os.getenv('PLAYWRIGHT_EXECUTABLE_PATH'), channel=os.getenv('PLAYWRIGHT_CHANNEL'))
        self.addCleanup(browser.close)
        page = self.page = browser.new_page(reduced_motion='reduce')
        page.set_default_timeout(5000)
        page.on('dialog', lambda d: d.accept())
        self.calls = []
        self.sample = {'driver': 'playwright', 'status': 200, 'highlightHtml': '<div class="gf-hl">'+HTML+'</div>'}

        def serve(route):
            path = urlsplit(route.request.url).path
            if path == '/auth/me':
                return route.fulfill(json={'role': 'editor', 'username': 'user'})
            if path in ('/crawler/editor/render-preview', '/crawler/selector/test'):
                self.calls.append(route.request.post_data_json)
                return route.fulfill(json={'code': 1, 'data': self.sample})
            asset = STATIC / path.lstrip('/')
            if asset.is_file():
                return route.fulfill(path=asset)
            return route.fulfill(json=[])

        page.route('**/*', serve)
        page.goto('http://127.0.0.1/editor.html', wait_until='networkidle')
        page.get_by_role('button', name='可视化选字段', exact=True).click()
        page.locator('#ew-source-url').fill(URL)
        self.dynamic = page.get_by_role('button', name='JS 动态页面采样', exact=True)

    def generate(self):
        page = self.page
        page.locator('#ew-field').fill('标题')
        page.locator('#ew-selector').fill('h3')
        page.locator('#ew-add-field').click()
        page.locator('#ew-create').click()
        expect(page.locator('#ew-picker')).not_to_be_visible()
        tree = ElementTree.fromstring(page.evaluate('editor.getXML()'))
        return [json.loads(p.text) for p in tree.findall(".//mxCell[@vertex='1']/JsonProperty")]

    def test_dynamic_creates_browser_source(self):
        self.dynamic.click()
        self.page.locator('.cf-editor-dialog').get_by_role('button',name='确认').click()
        expect(self.page.locator('#ew-html')).to_have_value(re.compile('甲'))
        nodes = self.generate()
        self.assertNotIn('request', [n['shape'] for n in nodes])
        render, = [n for n in nodes if n['shape'] == 'render']
        self.assertEqual((render['render-url'], render['render-driver'], render['render-require-js']),
                         (URL, 'playwright', '1'))
        self.assertEqual((render['render-wait-timeout'], render['render-settle']), ('12000', '600'))

    def test_wait_selector_is_saved_and_host_changes_require_resampling(self):
        page = self.page
        selector = 'article[data-state="ready"]'
        page.locator('#ew-wait-for').fill(selector)
        self.dynamic.click()
        self.page.locator('.cf-editor-dialog').get_by_role('button',name='确认').click()
        expect(page.locator('#ew-html')).to_have_value(HTML)
        self.assertEqual(self.calls, [{'url': URL, 'waitFor': selector}])
        page.locator('#ew-source-url').fill(URL+'/changed')
        page.locator('#ew-create').click()
        expect(page.locator('#ew-pick-note')).to_contain_text('重新采样')
        page.locator('#ew-source-url').fill(URL)
        node, = [n for n in self.generate() if n['shape'] == 'render']
        self.assertEqual(node['render-wait-selector'], selector)

    def test_static_sample_replaces_dynamic_source(self):
        self.dynamic.click()
        self.page.locator('.cf-editor-dialog').get_by_role('button',name='确认').click()
        expect(self.page.locator('#ew-html')).to_have_value(HTML)
        self.page.locator('#ew-load-url').click()
        expect(self.page.locator('#ew-sample-mode')).to_contain_text('静态样本')
        shapes = [n['shape'] for n in self.generate()]
        self.assertIn('request', shapes)
        self.assertNotIn('render', shapes)

    def test_failed_sample_cannot_replace_manual_input(self):
        page = self.page
        page.locator('#ew-html').fill(HTML)
        self.sample['driver'] = 'http'
        self.dynamic.click()
        self.page.locator('.cf-editor-dialog').get_by_role('button',name='确认').click()
        expect(page.locator('#ew-pick-note')).to_contain_text('动态采样失败')
        expect(page.locator('#ew-html')).to_have_value(HTML)
        page.locator('#ew-source-url').fill('https://user:secret@example.com/')
        self.dynamic.click()
        expect(page.locator('#ew-pick-note')).to_contain_text('不含账号密码')
        self.assertEqual(len(self.calls), 1)
