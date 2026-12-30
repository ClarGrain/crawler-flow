"""Full data workflow and explicit connection actions use isolated mock APIs only."""
import os
import unittest
from pathlib import Path
from urllib.parse import urlsplit, parse_qs
from playwright.sync_api import sync_playwright, expect

STATIC=Path(__file__).resolve().parents[2]/'public'

class DataFinishedTest(unittest.TestCase):
 def test_full_excel_schedule_history_and_safe_image_preview(self):
  external=[];writes=[]
  def serve(route):
   url=urlsplit(route.request.url);path=url.path
   if url.hostname not in ('127.0.0.1',):
    external.append(route.request.url);return route.abort()
   if path=='/auth/me':return route.fulfill(json={'role':'admin','authEnabled':True})
   body=route.request.post_data_json if route.request.method=='POST' else None
   if body is not None:writes.append((path,body))
   data={}
   if path.endswith('/datasets'):data=[{'id':'f','name':'示例','savedRows':6001,'batches':2}]
   elif path.endswith('/executions'):data=[{'id':'new','savedRows':6001},{'id':'old','savedRows':2}]
   elif path.endswith('/rows') and parse_qs(url.query).get('q')==['absent']:
    data={'rows':[],'fields':[],'total':0,'savedRows':6001,'serverSide':True}
   elif path.endswith('/rows'):data={'rows':[{'id':'1','image':'https://public.invalid/image.png'}],'fields':['id','image'],'total':6001,'savedRows':6001,'serverSide':True}
   elif path.endswith('/quality-rule'):data={'configured':False}
   elif path.endswith('/policies'):data={'export_enabled':'0','archive_enabled':'0','retention_days':90}
   elif path.endswith('/change-rule'):data={'enabled':'0','threshold_percent':10}
   elif path=='/crawler/export-tasks':data={'id':'export1'} if body else [{'id':'export1','status':'DONE','format':'xlsx','rowCount':6001,'expiresAt':'2099-01-01','downloadUrl':'/download'}]
   elif path.endswith('/export1'):data={'status':'DONE','format':'xlsx','rowCount':6001,'downloadUrl':'/download'}
   elif path.endswith('/compare'):data={'comparisonId':'c','added':[],'removed':[],'changed':[],'addedTotal':0,'removedTotal':0,'changedTotal':321,'unchanged':5680,'pages':2,'page':1}
   elif path.endswith('/compare-page'):data={'comparisonId':'c','added':[],'removed':[],'changed':[],'addedTotal':0,'removedTotal':0,'changedTotal':321,'unchanged':5680,'pages':2,'page':2}
   else:
    asset=STATIC/path.lstrip('/')
    if asset.is_file():return route.fulfill(path=asset)
   return route.fulfill(json={'code':1,'data':data})
  with sync_playwright() as pw:
   browser=pw.chromium.launch(executable_path=os.getenv('PLAYWRIGHT_EXECUTABLE_PATH'), channel=os.getenv('PLAYWRIGHT_CHANNEL'))
   try:
    page=browser.new_page(viewport={'width':1360,'height':1000});errors=[];page.on('pageerror',lambda e:errors.append(str(e)))
    page.route('**/*',serve);page.goto('http://127.0.0.1/data-center.html',wait_until='networkidle')
    expect(page.locator('#dc-total')).to_contain_text('6001')
    expect(page.get_by_role('button',name='预览图片')).to_be_visible();self.assertEqual(external,[])
    page.locator('#dc-format').select_option('xlsx');page.locator('#dc-export-all').click()
    expect(page.locator('#dc-export-status')).to_contain_text('6001 行')
    self.assertEqual(next(body['format'] for path,body in writes if path=='/crawler/export-tasks'),'xlsx')
    for arrow in ('↑','↓'):
     page.locator('#dc-table thead th').filter(has_text='id').click()
     expect(page.locator('#dc-table thead')).to_contain_text('id '+arrow)
    with page.expect_request(lambda r:r.url.endswith('/crawler/export-tasks') and r.method=='POST') as sent:
     page.locator('#dc-export').click()
    self.assertEqual(sent.value.post_data_json['sort'],'id')
    self.assertTrue(sent.value.post_data_json['desc'])
    page.locator('#dc-query').fill('absent')
    page.locator('#dc-search').click()
    expect(page.locator('#dc-total')).to_contain_text('命中 0 行')
    page.locator('#dc-export').click()
    expect(page.locator('#dc-export-status')).to_contain_text('没有匹配数据')
    page.locator('#dc-query').fill('new filter')
    with page.expect_request(lambda r:r.url.endswith('/crawler/export-tasks') and r.method=='POST',timeout=5000) as updated:
     page.locator('#dc-export').click()
    self.assertEqual(updated.value.post_data_json['q'],'new filter')
    self.assertEqual(updated.value.post_data_json['columns'],['id','image'])
    page.locator('[data-panel=exports]').click();page.locator('#dc-export-history').click()
    expect(page.locator('#dc-history')).to_contain_text('xlsx');expect(page.locator('#dc-history a')).to_have_attribute('href','/download')
    page.locator('#dc-export-enabled').check();page.locator('#dc-save-export').click()
    expect(page.locator('#dc-policy-status')).to_contain_text('已保存')
    self.assertTrue(next(body['exportEnabled'] for path,body in writes if path.endswith('/policies')))
    page.locator('[data-panel=compare]').click();page.locator('#dc-diff').click()
    expect(page.locator('#dc-diff-result')).to_contain_text('变化 321')
    page.locator('#dc-diff-next').click();expect(page.locator('#dc-diff-page')).to_contain_text('第 2 / 2')
    for width in (390,1360):
     page.set_viewport_size({'width':width,'height':1000});page.locator('[data-panel=exports]').click()
     self.assertLessEqual(page.evaluate('document.documentElement.scrollWidth-innerWidth'),2)
    self.assertEqual(errors,[]);self.assertEqual(external,[])
   finally:browser.close()
 def test_schema_preview_is_explicit_and_invalidated_before_create(self):
  connections=[];writes=[]
  def serve(route):
   path=urlsplit(route.request.url).path
   if path.endswith('/usage'):return route.fulfill(json={'code':1,'data':{'usageCount':0,'health':{'status':'NOT_TESTED'}}})
   if path.endswith('/datasets'):return route.fulfill(json={'code':1,'data':[]})
   if path.endswith('/tables'):connections.append(path);return route.fulfill(json={'code':1,'data':[{'name':'existing'}]})
   if path.endswith('/preview'):writes.append(route.request.post_data_json);return route.fulfill(json={'code':1,'data':{'token':'once','ddl':'create table new_items (title text)','warning':'确认后创建'}})
   if path.endswith('/create'):writes.append(route.request.post_data_json);return route.fulfill(json={'code':1,'data':True})
   asset=STATIC/path.lstrip('/')
   if asset.is_file():return route.fulfill(path=asset)
   return route.fulfill(json={'code':1,'data':{}})
  with sync_playwright() as pw:
   browser=pw.chromium.launch(executable_path=os.getenv('PLAYWRIGHT_EXECUTABLE_PATH'), channel=os.getenv('PLAYWRIGHT_CHANNEL'))
   try:
    page=browser.new_page(viewport={'width':390,'height':1000});errors=[];page.on('pageerror',lambda e:errors.append(str(e)))
    page.route('**/*',serve);page.goto('http://127.0.0.1/datasource-schema.html?id=ds',wait_until='networkidle')
    self.assertEqual(connections,[])
    page.locator('#ds-tables').click();expect(page.locator('#ds-table option')).to_have_count(1)
    page.locator('#ds-new-table').fill('new_items');page.locator('#ds-preview').click();expect(page.locator('#ds-create')).to_be_enabled()
    page.locator('#ds-new-table').fill('different');expect(page.locator('#ds-create')).to_be_disabled()
    self.assertEqual(len(writes),1)
    page.locator('#ds-preview').click();expect(page.locator('#ds-create')).to_be_enabled()
    page.on('dialog',lambda dialog:dialog.accept());page.locator('#ds-create').click();expect(page.locator('#ds-sql')).to_contain_text('建表成功')
    self.assertEqual(writes[-1],{'token':'once'});self.assertEqual(errors,[])
    self.assertLessEqual(page.evaluate('document.documentElement.scrollWidth-innerWidth'),2)
   finally:browser.close()

if __name__=='__main__':unittest.main()
