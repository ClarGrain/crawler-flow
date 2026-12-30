"""Request retry settings survive a visit to the editor property form."""
import os
import unittest
from pathlib import Path
from urllib.parse import urlsplit

from playwright.sync_api import sync_playwright, expect

STATIC = Path(__file__).resolve().parents[2] / 'public'


class HttpRetrySettingsTest(unittest.TestCase):
    def test_retry_settings_round_trip(self):
        def serve(route):
            path = urlsplit(route.request.url).path
            if path == '/auth/me':
                return route.fulfill(json={'role': 'editor', 'username': 'user'})
            asset = STATIC / path.lstrip('/')
            if asset.is_file():
                return route.fulfill(path=asset)
            return route.fulfill(json=[])

        with sync_playwright() as pw:
            browser = pw.chromium.launch(executable_path=os.getenv('PLAYWRIGHT_EXECUTABLE_PATH'), channel=os.getenv('PLAYWRIGHT_CHANNEL'))
            try:
                page = browser.new_page(viewport={'width': 1400, 'height': 950}, reduced_motion='reduce')
                page.route('**/*', serve)
                page.goto('http://127.0.0.1/editor.html', wait_until='networkidle', timeout=60000)
                for shape in ('request', 'jsonApi'):
                    page.evaluate("""shape => {
                        const g=editor.graph;
                        const cell=g.insertVertex(g.getDefaultParent(),null,shape,220,120,64,64,shape);
                        cell.data=new JsonProperty({shape, url:'https://example.invalid/',method:'GET',
                            'retry-count':'1','retry-interval-ms':'500'});
                        g.setSelectionCell(cell);
                    }""", shape)
                    panel = page.locator('.properties-container')
                    expect(panel.locator('[name=value]').first).to_have_value(shape, timeout=12000)
                    count = panel.locator('[name=retry-count]')
                    expect(count).to_have_value('1')
                    expect(panel.locator('[name=retry-interval-ms]')).to_have_value('500')
                    count.fill('2')
                    self.assertEqual(page.evaluate("""() => {
                        serializeForm();
                        const config=editor.getSelectedCell().data;
                        return [config.get('retry-count'), config.get('retry-interval-ms')];
                    }"""), ['2', '500'])
            finally:
                browser.close()
