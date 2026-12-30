"""Data center interactions use project assets and mock APIs only."""
import os
import unittest
from pathlib import Path
from urllib.parse import parse_qs,urlsplit
from playwright.sync_api import sync_playwright,expect
STATIC=Path(__file__).resolve().parents[2]/'public'
class DataCenterTest(unittest.TestCase):
 def test_explore_quality_analysis_and_compare(self):
  rows=[{'id':'1','价格':10,'名称':'图书 A'},{'id':'2','价格':20,'名称':'图书 B'}]
  def serve(route):
   u=urlsplit(route.request.url);q=parse_qs(u.query);path=u.path
   if path=='/auth/me':return route.fulfill(json={'role':'viewer','authEnabled':True})
   if path.endswith('/datasets'):return route.fulfill(json={'code':1,'data':[{'id':'f','name':'图书采集','savedRows':2,'batches':2,'dataBytes':100}]})
   if path.endswith('/executions'):return route.fulfill(json={'code':1,'data':[{'id':'new','status':'SUCCESS','startTime':'2026-12-29','savedRows':2},{'id':'old','status':'SUCCESS','startTime':'2026-12-28','savedRows':2}]})
   if path.endswith('/rows'):
    data=rows if not q.get('q') else [rows[0]]
    return route.fulfill(json={'code':1,'data':{'rows':data,'total':len(data),'savedRows':2,'sampledRows':2,'fields':['id','价格','名称'],'limited':False,'limit':5000}})
   if path.endswith('/validate'):return route.fulfill(json={'code':1,'data':{'passed':True,'issues':[],'savedRows':2}})
   if path.endswith('/analysis'):return route.fulfill(json={'code':1,'data':{'average':15,'rows':2}})
   if path.endswith('/compare'):return route.fulfill(json={'code':1,'data':{'added':[],'removed':[],'changed':[{'key':'1','before':{'价格':9},'after':{'价格':10}}],'unchanged':1,'limited':False}})
   asset=STATIC/(path.lstrip('/') or 'data-center.html')
   if asset.is_file():return route.fulfill(path=asset)
   return route.fulfill(json={})
  with sync_playwright() as p:
   browser=p.chromium.launch(executable_path=os.getenv('PLAYWRIGHT_EXECUTABLE_PATH'), channel=os.getenv('PLAYWRIGHT_CHANNEL'))
   try:
    page=browser.new_page(viewport={'width':1360,'height':1000})
    errors=[];page.on('pageerror',lambda e:errors.append(str(e)))
    page.route('**/*',serve);page.goto('http://127.0.0.1/data-center.html')
    expect(page.locator('#dc-table tbody tr')).to_have_count(2)
    page.locator('[data-panel=quality]').click();page.locator('#dc-required').fill('id,名称');page.locator('#dc-number').fill('价格');page.locator('#dc-validate').click()
    expect(page.locator('#dc-quality-result')).to_contain_text('验收通过')
    page.locator('[data-panel=analysis]').click();page.locator('#dc-analysis-field').select_option('价格');page.locator('#dc-question').fill('价格的平均值');page.locator('#dc-analyze').click()
    expect(page.locator('#dc-analysis-result')).to_contain_text('15')
    page.locator('[data-panel=compare]').click();page.locator('#dc-diff').click();expect(page.locator('#dc-diff-result')).to_contain_text('变化 1')
    page.locator('[data-panel=storage]').click();expect(page.locator('#dc-preview-cleanup')).to_be_disabled()
    for w in (1360,390):
     page.set_viewport_size({'width':w,'height':1000});page.locator('[data-panel=browse]').click()
     self.assertLessEqual(page.evaluate('document.documentElement.scrollWidth-innerWidth'),1)
    self.assertEqual(errors,[])
   finally:browser.close()
 def test_cleanup_preview_cannot_survive_scope_changes(self):
  pending=[];deleted=[]
  def serve(route):
   u=urlsplit(route.request.url);path=u.path
   if path=='/auth/me':return route.fulfill(json={'role':'admin','authEnabled':True})
   if path.endswith('/datasets'):return route.fulfill(json={'code':1,'data':[{'id':'a','name':'图书 A','savedRows':10},{'id':'b','name':'图书 B','savedRows':20}]})
   if path.endswith('/executions'):return route.fulfill(json={'code':1,'data':[{'id':'e1','status':'SUCCESS','savedRows':10},{'id':'e2','status':'SUCCESS','savedRows':10}]})
   if path.endswith('/rows'):return route.fulfill(json={'code':1,'data':{'rows':[],'fields':[],'total':0,'savedRows':0}})
   if path.endswith('/cleanup-preview'):
    pending.append(route)
    return
   if path.endswith('/cleanup'):
    deleted.append(route.request.post_data_json)
    return route.fulfill(json={'code':1,'data':{'deleted':10}})
   if path.endswith('/quality-rule'):return route.fulfill(json={'code':1,'data':{'configured':False}})
   asset=STATIC/(path.lstrip('/') or 'data-center.html')
   if asset.is_file():return route.fulfill(path=asset)
   return route.fulfill(json={'code':1,'data':{}})
  with sync_playwright() as p:
   browser=p.chromium.launch(executable_path=os.getenv('PLAYWRIGHT_EXECUTABLE_PATH'), channel=os.getenv('PLAYWRIGHT_CHANNEL'))
   try:
    page=browser.new_page(viewport={'width':1360,'height':1000})
    errors=[];page.on('pageerror',lambda e:errors.append(str(e)))
    page.route('**/*',serve)
    page.goto('http://127.0.0.1/data-center.html',wait_until='networkidle')
    page.locator('[data-panel=storage]').click()
    page.locator('#dc-cutoff').fill('2026-12-20')
    def begin():
     with page.expect_request('**/cleanup-preview?*'):
      page.locator('#dc-preview-cleanup').click()
     page.wait_for_timeout(30)
     self.assertTrue(pending)
    def finish():
     pending.pop(0).fulfill(json={'code':1,'data':{'count':10,'token':'preview-a','before':'2026-12-20','expiresInSeconds':300,'scope':'仅删除历史输出行'}})
     page.wait_for_timeout(50)
    # A 的慢响应不能在切换到 B 后重新启用删除。
    begin()
    page.locator('#dc-flow').select_option('b')
    expect(page.locator('#dc-execution option')).to_have_count(3)
    finish()
    expect(page.locator('#dc-cleanup')).to_be_disabled()
    # 同一数据集切换执行批次也使在途预览失效。
    begin()
    page.locator('#dc-execution').select_option('e1')
    finish()
    expect(page.locator('#dc-cleanup')).to_be_disabled()
    # 日期变化不能沿用旧令牌，之后改回原日期也不能复活。
    begin()
    page.locator('#dc-cutoff').fill('2026-12-21')
    finish()
    expect(page.locator('#dc-cleanup')).to_be_disabled()
    page.locator('#dc-cutoff').fill('2026-12-20')
    expect(page.locator('#dc-cleanup')).to_be_disabled()
    # 已拿到的令牌在切换批次后同样不可执行，即使脚本派发点击事件。
    begin();finish()
    expect(page.locator('#dc-cleanup')).to_be_enabled()
    page.locator('#dc-execution').select_option('e2')
    expect(page.locator('#dc-cleanup')).to_be_disabled()
    page.locator('#dc-cleanup').dispatch_event('click')
    self.assertEqual(deleted,[])
    # 未触发 DOM 事件的值变化也必须在提交前被范围核对发现。
    begin();finish()
    expect(page.locator('#dc-cleanup')).to_be_enabled()
    page.evaluate("document.querySelector('#dc-cutoff').value='2026-12-22'")
    page.locator('#dc-cleanup').dispatch_event('click')
    expect(page.locator('#dc-cleanup')).to_be_disabled()
    self.assertEqual(deleted,[])
    page.locator('#dc-cutoff').fill('2026-12-20')
    # 当前范围的有效预览包含名称、日期，再确认才提交一次。
    begin();finish()
    expect(page.locator('#dc-cleanup')).to_be_enabled()
    confirmations=[]
    def confirm(dialog):
     confirmations.append(dialog.message)
     dialog.accept()
    page.on('dialog',confirm)
    page.locator('#dc-cleanup').click()
    expect(page.locator('#dc-cleanup-result')).to_contain_text('已删除 10 行')
    self.assertEqual(len(deleted),1)
    self.assertEqual(len(confirmations),1)
    self.assertIn('图书 B',confirmations[0])
    self.assertIn('2026-12-20',confirmations[0])
    self.assertEqual(errors,[])
   finally:browser.close()

if __name__=='__main__':unittest.main()
