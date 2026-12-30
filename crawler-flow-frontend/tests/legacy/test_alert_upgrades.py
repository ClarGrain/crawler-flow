"""Isolated rule form and handling controls, no real notifications."""
import os,unittest
from pathlib import Path
from urllib.parse import urlsplit
from playwright.sync_api import sync_playwright,expect
class AlertUpgradeBrowserTest(unittest.TestCase):
 def test_new_rule_options_and_delivery_controls(self):
  st=Path(__file__).resolve().parents[2]/'public'
  with sync_playwright() as p:
   b=p.chromium.launch(executable_path=os.getenv('PLAYWRIGHT_EXECUTABLE_PATH'), channel=os.getenv('PLAYWRIGHT_CHANNEL'))
   try:
    page=b.new_page();errors=[];page.on('pageerror',lambda e:errors.append(str(e)))
    def route(r):
     path=urlsplit(r.request.url).path
     if path=='/alerts/rules':return r.fulfill(json={'code':1,'data':[]})
     if path=='/alerts/records':return r.fulfill(json={'content':[{'id':'test','status':'RESOLVED','message':'test','notified':'0','ruleName':'minimum','flowName':'sample'}],'totalElements':1})
     if path=='/alerts/summary':return r.fulfill(json={'code':1,'data':{'openCount':0,'todayCount':1}})
     if path=='/crawler/list':return r.fulfill(json={'content':[]})
     asset=st/path.lstrip('/')
     if asset.is_file():return r.fulfill(path=asset)
     return r.fulfill(json={'code':1,'data':{}})
    page.route('**/*',route);page.goto('http://127.0.0.1/alerts.html')
    expect(page.locator('#records-body')).to_contain_text('已恢复');expect(page.locator('[data-alert-delivery]')).to_be_visible();page.locator('#gf-new-rule').click()
    options=page.locator('#gf-rule-form select[name=type] option')
    self.assertEqual(options.count(),6)
    self.assertEqual(errors,[])
   finally:b.close()
if __name__=='__main__':unittest.main()
