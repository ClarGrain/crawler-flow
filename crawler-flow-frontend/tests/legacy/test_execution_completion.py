"""Offline checks for cross-page selection, filters and per-flow calendar editing."""
import json,os,unittest
from pathlib import Path
from urllib.parse import urlsplit,parse_qs
from playwright.sync_api import sync_playwright,expect
STATIC=Path(__file__).resolve().parents[2]/'public'

class ExecutionCompletionTest(unittest.TestCase):
 def test_cross_page_selection_and_duration_filters(self):
  with sync_playwright() as p:
   b=p.chromium.launch(executable_path=os.getenv('PLAYWRIGHT_EXECUTABLE_PATH'), channel=os.getenv('PLAYWRIGHT_CHANNEL'))
   try:
    page=b.new_page(reduced_motion='reduce');calls=[]
    def serve(r):
     u=urlsplit(r.request.url);q=parse_qs(u.query);path=u.path
     if path=='/auth/me':return r.fulfill(json={'username':'test','role':'admin'})
     if path=='/crawler/executions':
      calls.append(q)
      allrows=[{'id':'one','flowName':'第1批','status':'FAILED','hasCheckpoint':True},{'id':'two','flowName':'第2批','status':'SUCCESS'}]
      rows=allrows if q.get('limit')==['200'] else [allrows[min(int(q.get('page',['1'])[0])-1,1)]]
      return r.fulfill(json={'content':rows,'totalElements':21})
     if path=='/crawler/executions/stats':return r.fulfill(json={'code':1,'data':{'total':2,'successRate':.5,'byFailureCategory':[]}})
     file=STATIC/(path.lstrip('/') or 'legacy-index.html')
     if file.is_file():return r.fulfill(path=file)
     return r.fulfill(json={'code':1,'data':[]})
    page.route('**/*',serve);page.goto('http://127.0.0.1/history.html')
    expect(page.locator('.finish-select')).to_have_count(1)
    page.locator('.finish-select').check()
    page.locator('#history-next').click()
    expect(page.locator('tr[data-id=two]')).to_be_visible()
    expect(page.get_by_text('已选 1 条（跨页保留）',exact=True)).to_be_visible()
    page.get_by_role('button',name='跨页选择当前筛选结果').click()
    expect(page.get_by_text('已选 2 条（跨页保留）',exact=True)).to_be_visible()
    page.locator('[name=minDuration]').fill('500')
    page.locator('#gf-history-filters button[type=submit]').click()
    page.wait_for_timeout(100)
    assert any(c.get('minDuration')==['500'] for c in calls)
   finally:b.close()

 def test_per_flow_schedule_form_loads_and_saves(self):
  with sync_playwright() as p:
   b=p.chromium.launch(executable_path=os.getenv('PLAYWRIGHT_EXECUTABLE_PATH'), channel=os.getenv('PLAYWRIGHT_CHANNEL'))
   try:
    page=b.new_page();writes=[]
    options=dict(timezone='Asia/Shanghai',weekdays='1,2,3,4,5',excludedDates='2027-01-01',includedDates='',misfirePolicy='skip')
    def serve(r):
     path=urlsplit(r.request.url).path
     if path=='/crawler/workspace/schedule-policy':
      if r.request.method=='POST':writes.append(r.request.post_data_json)
      return r.fulfill(json={'code':1,'data':options})
     file=STATIC/path.lstrip('/')
     if file.is_file():return r.fulfill(path=file)
     return r.fulfill(json=[])
    page.route('**/*',serve);page.goto('http://127.0.0.1/editCron.html?id=flow')
    field=page.locator('[name=timezone]')
    expect(field).to_have_value('Asia/Shanghai')
    field.fill('UTC')
    page.get_by_role('button',name='保存此流程日历').click()
    expect(page.get_by_text('日历已保存，已启用的调度也已刷新。')).to_be_visible()
    self.assertEqual(writes[0]['timezone'],'UTC')
   finally:b.close()

if __name__=='__main__':unittest.main()
