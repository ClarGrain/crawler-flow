"""Local analysis examples and stale-scope handling. Static files and mock data only."""
import os,unittest
from pathlib import Path
from urllib.parse import urlsplit,parse_qs
from playwright.sync_api import sync_playwright,expect
STATIC=Path(__file__).resolve().parents[2]/'public'

class LocalAnalysisUITest(unittest.TestCase):
 def test_examples_infer_fields_and_ignore_old_scope_results(self):
  requests=[];pending=[];external=[]
  def serve(route):
   u=urlsplit(route.request.url);path=u.path
   if u.hostname!='127.0.0.1':external.append(route.request.url);return route.abort()
   if path=='/auth/me':return route.fulfill(json={'role':'admin','authEnabled':True})
   data={}
   if path.endswith('/datasets'):data=[{'id':'a','name':'图书A','savedRows':6,'batches':2},{'id':'b','name':'图书B','savedRows':3,'batches':1}]
   elif path.endswith('/executions'):data=[{'id':'new','savedRows':3},{'id':'old','savedRows':3}]
   elif path.endswith('/rows'):data={'rows':[{'书名':'A','价格':'£12','库存':'In stock'}],'fields':['书名','价格','库存'],'total':1,'savedRows':1,'serverSide':True}
   elif path.endswith('/analysis'):
    requests.append(parse_qs(u.query,keep_blank_values=True))
    if len(requests)==1:
     data={'operation':'按日字段趋势','field':'价格','rows':6,'time':{'applied':True,'from':'2027-04-04','to':'2027-04-10','timezone':'Asia/Shanghai'},'points':[]}
    else:pending.append(route);return
   elif path.endswith('/quality-rule'):data={'configured':False}
   else:
    f=STATIC/path.lstrip('/')
    if f.is_file():return route.fulfill(path=f)
   return route.fulfill(json={'code':1,'data':data})
  with sync_playwright() as p:
   browser=p.chromium.launch(executable_path=os.getenv('PLAYWRIGHT_EXECUTABLE_PATH'), channel=os.getenv('PLAYWRIGHT_CHANNEL'))
   try:
    page=browser.new_page(viewport={'width':1360,'height':1000});errors=[];page.on('pageerror',lambda e:errors.append(str(e)))
    page.route('**/*',serve);page.goto('http://127.0.0.1/data-center.html',wait_until='networkidle')
    expect(page.locator('#dc-total')).to_contain_text('1')
    page.locator('[data-panel=analysis]').click()
    expect(page.locator('#dc-analysis-field')).to_have_value('')
    page.locator('#dc-analysis-examples [data-question="最近7天价格趋势"]').click()
    expect(page.locator('#dc-question')).to_have_value('最近7天价格趋势')
    page.locator('#dc-analyze').click()
    expect(page.locator('#dc-analysis-summary')).to_contain_text('按日字段趋势')
    self.assertEqual(requests[0]['field'],['']);self.assertEqual(requests[0]['key'],[''])
    page.locator('#dc-analysis-key').select_option('书名')
    page.locator('#dc-question').fill('过去一个月按书名哪些图书涨价最多')
    page.locator('#dc-analyze').click()
    page.wait_for_timeout(70);self.assertEqual(len(pending),1)
    page.locator('#dc-flow').select_option('b')
    page.wait_for_timeout(100)
    pending.pop().fulfill(json={'code':1,'data':{'operation':'旧数据集结果','field':'价格','rows':6}})
    expect(page.locator('#dc-analysis-summary')).to_contain_text('旧结果已忽略')
    expect(page.locator('#dc-analysis-result')).not_to_contain_text('旧数据集结果')
    page.set_viewport_size({'width':390,'height':900})
    self.assertLessEqual(page.evaluate('document.documentElement.scrollWidth-innerWidth'),2)
    self.assertEqual(errors,[]);self.assertEqual(external,[])
   finally:browser.close()

if __name__=='__main__':unittest.main()
