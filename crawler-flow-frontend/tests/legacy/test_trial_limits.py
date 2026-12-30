"""A small trial is always bounded, including after toggling modes."""
import os
import unittest
from pathlib import Path
from urllib.parse import urlsplit
from playwright.sync_api import expect, sync_playwright

STATIC = Path(__file__).resolve().parents[2] / "public"


class TrialLimitsTest(unittest.TestCase):
    def test_trial_limits_and_promotion(self):
        calls = []
        def serve(route):
            path = urlsplit(route.request.url).path
            if path == '/crawler/list':
                return route.fulfill(json={'content': [{'id':'one','name':'试跑测试','enabled':'0'}], 'totalElements': 1})
            if path == '/auth/me':
                return route.fulfill(json={'username':'tester','role':'admin'})
            if path == '/crawler/run-params':
                calls.append(route.request.post_data_json)
                return route.fulfill(json={'code':1,'data':dict(trialId='trial',limit=3,outputCount=3,outputs=[],durationMs=5)})
            if path == '/crawler/trials/promote':
                calls.append('promote')
                return route.fulfill(json={'code':1,'data':{'status':'FORMAL'}})
            asset=STATIC / path.lstrip('/')
            if asset.is_file():
                return route.fulfill(path=asset)
            return route.fulfill(json={'code':1,'data':[]})

        with sync_playwright() as pw:
            browser=pw.chromium.launch(executable_path=os.getenv('PLAYWRIGHT_EXECUTABLE_PATH'), channel=os.getenv('PLAYWRIGHT_CHANNEL'))
            try:
                p=browser.new_page(reduced_motion='reduce')
                p.route('**/*',serve)
                p.goto('http://127.0.0.1/crawlerList.html',wait_until='networkidle')
                p.locator('.btn-more[data-id="one"]').click()
                p.locator('#gf-flow-menu .btn-param-run').click()
                selector=p.locator('#gf-pr-trial')
                limit=p.locator('#gf-pr-limit')
                selector.check()
                expect(limit).to_have_value('10')
                expect(limit).to_have_attribute('max','10')
                for invalid in ['0','-2','2.5','11','']:
                    limit.fill(invalid)
                    p.locator('#gf-pr-run').click()
                    expect(p.locator('#gf-pr-result')).to_contain_text('整数')
                self.assertEqual(calls,[])
                selector.uncheck()
                expect(limit).to_have_value('0')
                selector.check()
                limit.fill('3')
                p.locator('#gf-pr-run').click()
                expect(p.locator('#gf-pr-promote')).to_be_visible()
                self.assertEqual(calls,[{'id':'one','params':{},'limit':3,'trial':True,'async':False}])
                p.locator('#gf-pr-promote').click()
                expect(p.locator('#gf-pr-promote')).to_be_disabled()
                self.assertEqual(calls[-1],'promote')
            finally:
                browser.close()
