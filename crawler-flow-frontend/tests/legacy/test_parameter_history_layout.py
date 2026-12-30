"""Long parameter history fits the trial dialog at desktop and phone widths."""
import os
import unittest
from pathlib import Path
from urllib.parse import urlsplit
from playwright.sync_api import expect, sync_playwright

STATIC = Path(__file__).resolve().parents[2] / 'public'

class ParameterHistoryLayoutTest(unittest.TestCase):
    def test_long_history_desktop_and_phone(self):
        for width in (1360, 390):
            with self.subTest(width=width):
                self.check_width(width)

    def check_width(self, width):
        params = '{"keyword":"' + '长历史参数' * 80 + '","flag":false,"count":0}'
        calls=[]
        def serve(route):
            path=urlsplit(route.request.url).path
            if path=='/crawler/list':
                return route.fulfill(json={'content':[{'id':'one','name':'参数测试','enabled':'0'}],'totalElements':1})
            if path=='/crawler/run-history':
                return route.fulfill(json={'code':1,'data':[dict(id='history',paramsJson=params,runLimit=3,createDate='2026-12-26')]})
            if path=='/crawler/param-schema':
                return route.fulfill(json={'code':1,'data':[dict(name='keyword',type='string',description='搜索关键词')]})
            if path=='/crawler/run-rerun':
                calls.append(route.request.post_data_json)
                return route.fulfill(json={'code':1,'data':{'outputCount':3}})
            asset=STATIC/path.lstrip('/')
            if asset.is_file(): return route.fulfill(path=asset)
            return route.fulfill(json={'code':1,'data':[]})
        with sync_playwright() as pw:
            browser=pw.chromium.launch(executable_path=os.getenv('PLAYWRIGHT_EXECUTABLE_PATH'), channel=os.getenv('PLAYWRIGHT_CHANNEL'))
            try:
                page=browser.new_page(viewport={'width':width,'height':1000})
                page.route('**/*',serve)
                page.goto('http://127.0.0.1/crawlerList.html',wait_until='networkidle')
                page.add_style_tag(content='* { animation: none !important; transition: none !important; }')
                page.locator('.btn-more[data-id="one"]').click()
                page.locator('#gf-flow-menu .btn-param-run').click()
                button=page.locator('#gf-pr-rerun')
                expect(button).to_be_visible()
                dialog=page.locator('.gf-param-dialog')
                self.assertTrue(dialog.evaluate('(e)=>e.scrollWidth<=e.clientWidth+1'))
                bounds=dialog.bounding_box()
                for element in (button,page.get_by_text('历史原参数',exact=True),page.locator('.gf-pr-schema-input')):
                    box=element.bounding_box()
                    self.assertGreaterEqual(box['x'],bounds['x'])
                    self.assertLessEqual(box['x']+box['width'],bounds['x']+bounds['width']+1)
                details=page.locator('#gf-pr-history-details')
                details.locator('summary').click()
                expect(details.locator('pre')).to_have_text(params)
                self.assertTrue(dialog.evaluate('(e)=>e.scrollWidth<=e.clientWidth+1'))
                button.click()
                expect(page.locator('#gf-pr-result')).to_contain_text('重跑完成')
                self.assertEqual(calls,[{'historyId':'history','async':False}])
            finally:
                browser.close()

if __name__=='__main__': unittest.main()
