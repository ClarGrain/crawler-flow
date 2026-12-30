"""Task center mock regression. No credentials or real tasks."""
import os,unittest
from pathlib import Path
from urllib.parse import urlsplit
from playwright.sync_api import sync_playwright,expect
class TaskCenterTest(unittest.TestCase):
 def test_queue_controls_and_read_only(self):
  static=Path(__file__).resolve().parents[2]/'public'
  with sync_playwright() as p:
   b=p.chromium.launch(executable_path=os.getenv('PLAYWRIGHT_EXECUTABLE_PATH'), channel=os.getenv('PLAYWRIGHT_CHANNEL'))
   try:
    page=b.new_page(viewport={'width':1200,'height':900},reduced_motion='reduce');calls=[]
    def serve(r):
     path=urlsplit(r.request.url).path
     if path=='/auth/me':return r.fulfill(json={'role':'editor'})
     if path=='/crawler/executions/tasks':return r.fulfill(json={'code':1,'data':{'items':[{'executionId':'run1','flowId':'f1','flowName':'Queued flow','state':'QUEUED','queuedAt':1},{'executionId':'run2','flowId':'f2','flowName':'Active flow','state':'RUNNING','nodeName':'Extract','outputCount':12,'completedNodes':2,'startedAt':1}],'active':1,'queued':1,'maxConcurrent':4,'queueCapacity':64,'schedulerEnabled':False,'timezone':'UTC','misfirePolicy':'skip'}})
     if path.endswith('/cancel') or path.endswith('/pause'):
      calls.append((path,r.request.method));return r.fulfill(json={'code':1,'message':'ok'})
     asset=static/path.lstrip('/')
     if asset.is_file():return r.fulfill(path=asset)
     return r.fulfill(json={})
    page.route('**/*',serve);page.goto('http://127.0.0.1/tasks.html');expect(page.locator('#tasks tr')).to_have_count(2);expect(page.locator('#scheduler')).to_contain_text('已关闭')
    page.locator('#tasks tr').first.get_by_text('取消',exact=True).click();page.locator('#tasks tr').nth(1).get_by_text('暂停',exact=True).click();self.assertEqual(calls,[('/crawler/executions/run1/cancel','POST'),('/crawler/executions/run2/pause','POST')])
   finally:b.close()
if __name__=='__main__':unittest.main()
