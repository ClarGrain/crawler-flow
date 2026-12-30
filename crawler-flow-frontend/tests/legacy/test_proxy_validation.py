"""Check literal proxy validation without submitting requests or contacting a proxy."""
import os
import unittest
from pathlib import Path
from urllib.parse import urlsplit

from playwright.sync_api import sync_playwright, expect

STATIC = Path(__file__).resolve().parents[2] / 'public'


class ProxyValidationTest(unittest.TestCase):
    def test_proxy_validation_in_editor_and_health(self):
        def serve(route):
            path = urlsplit(route.request.url).path
            if path == '/auth/me':
                return route.fulfill(json={'role': 'editor', 'username': 'user'})
            if path == '/crawler/proxies/health':
                return route.fulfill(json={'code': 1, 'data': [
                    dict(display='example.invalid:0', source='db', health='invalid', enabled='1')]})
            asset = STATIC / path.lstrip('/')
            if asset.is_file():
                return route.fulfill(path=asset)
            return route.fulfill(json={'code': 1, 'data': []})

        with sync_playwright() as pw:
            browser = pw.chromium.launch(executable_path=os.getenv('PLAYWRIGHT_EXECUTABLE_PATH'), channel=os.getenv('PLAYWRIGHT_CHANNEL'))
            try:
                page = browser.new_page(reduced_motion='reduce')
                page.route('**/*', serve)
                page.goto('http://127.0.0.1/editor.html', wait_until='networkidle', timeout=60000)
                page.wait_for_function('!!window.gfEditorWorkbench')
                def messages(value):
                    return page.evaluate("""value => {
                        editor.graph.getModel().getRoot().data.set('proxy-pool', value);
                        return gfEditorWorkbench.validate().errors.map(item=>item.text).filter(t=>t.includes('代理'));
                    }""", value)
                for value in ('host:0', 'host:65536', 'host:9.5', 'ftp://host:21',
                              'host:80;http://tester:privateValue@host:-1'):
                    errors = messages(value)
                    self.assertTrue(errors, value)
                    self.assertNotIn('privateValue', str(errors))
                for value in ('host:1,host:65535', 'socks5://user:pass@host:1080', '${pool}'):
                    self.assertEqual(messages(value), [])
                page.goto('http://127.0.0.1/credentials.html')
                expect(page.locator('#proxy-list')).to_contain_text('配置无效')
            finally:
                browser.close()
