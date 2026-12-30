"""Replay controls and collaboration baselines use only local mock responses."""
import hashlib
import os
import unittest
from pathlib import Path
from urllib.parse import urlsplit,parse_qs
from playwright.sync_api import sync_playwright,expect

STATIC=Path(__file__).resolve().parents[2]/'public'
XML='''<mxGraphModel><root>
<mxCell id="0"><JsonProperty as="data">{"flowName":"正式流程"}</JsonProperty></mxCell><mxCell id="1" parent="0"/>
<mxCell id="2" value="开始" style="start" parent="1" vertex="1"><mxGeometry x="80" y="100" width="64" height="64" as="geometry"/><JsonProperty as="data">{"shape":"start"}</JsonProperty></mxCell>
<mxCell id="3" value="赋值节点" style="variable" parent="1" vertex="1"><mxGeometry x="270" y="100" width="64" height="64" as="geometry"/><JsonProperty as="data">{"shape":"variable","variable-name":["value"],"variable-value":["remote"]}</JsonProperty></mxCell>
<mxCell id="4" value="输出节点" style="output" parent="1" vertex="1"><mxGeometry x="460" y="100" width="64" height="64" as="geometry"/><JsonProperty as="data">{"shape":"output","output-name":["value"],"output-value":["value"]}</JsonProperty></mxCell>
<mxCell id="5" parent="1" edge="1" source="2" target="3"><mxGeometry relative="1" as="geometry"/><JsonProperty as="data">{"condition":""}</JsonProperty></mxCell>
<mxCell id="6" parent="1" edge="1" source="3" target="4"><mxGeometry relative="1" as="geometry"/><JsonProperty as="data">{"condition":""}</JsonProperty></mxCell>
</root></mxGraphModel>'''
EVENTS=[dict(nodeId=str(i),nodeName=n,status=s,durationMs=ms) for i,n,s,ms in [(2,'开始','SUCCESS',1),(3,'赋值节点','SUCCESS',30),(4,'输出节点','FAILED',12)]]
class EditorReplayTest(unittest.TestCase):
 @classmethod
 def setUpClass(cls):
  cls.pw=sync_playwright().start()
  cls.browser=cls.pw.chromium.launch(executable_path=os.getenv('PLAYWRIGHT_EXECUTABLE_PATH'), channel=os.getenv('PLAYWRIGHT_CHANNEL'))
 @classmethod
 def tearDownClass(cls):
  cls.browser.close();cls.pw.stop()
 def setUp(self):
  self.page=self.browser.new_page(viewport={'width':1440,'height':960},reduced_motion='reduce')
  self.addCleanup(self.page.close)
  self.page.set_default_timeout(15000)
  self.calls=[];self.saves=[];self.errors=[];self.user='one'
  self.page.on('pageerror',lambda e:self.errors.append(str(e)))
  self.page.on('dialog',lambda d:d.accept())
  self.page.route('**/*',self.serve)
 def serve(self,r):
  u=urlsplit(r.request.url);path=u.path;self.calls.append(path)
  if path=='/auth/me':return r.fulfill(json=dict(username=self.user,tenantId='default',role='editor'))
  if path=='/crawler/xml':return r.fulfill(body=XML,content_type='application/xml')
  if path=='/crawler/editor/revision':return r.fulfill(json={'code':1,'data':{'xml':XML,'revision':hashlib.sha256(XML.encode()).hexdigest()}})
  if path=='/crawler/editor/save':
   self.saves.append(r.request.post_data_json)
   return r.fulfill(json={'code':1,'data':{'conflict':False,'id':'flow','revision':'new-revision'}})
  if path=='/crawler/executions':
   return r.fulfill(json={'content':[{'id':'run-one','flowId':'flow','status':'FAILED','startTime':'2026-12-29 16:00:00'}],'totalElements':1})
  if path=='/crawler/executions/run-one':
   return r.fulfill(json={'code':1,'data':{'id':'run-one','flowId':'flow','status':'FAILED','flowName':'正式流程','outputCount':1,'savedCount':1,'nodeTimingsJson':__import__('json').dumps(EVENTS)}})
  if path=='/crawler/executions/run-one/progress':
   return r.fulfill(json={'code':1,'data':{'state':'FAILED','nodeTimings':EVENTS,'outputCount':1,'preview':[{'内容':'真实样本'}]}})
  if path=='/crawler/editor/draft':return r.fulfill(json={'code':1,'data':{}})
  asset=STATIC/path.lstrip('/')
  if asset.is_file():return r.fulfill(path=asset)
  return r.fulfill(json=[])
 def test_deep_link_play_pause_steps_jump_and_no_model_changes(self):
  p=self.page;p.goto('http://127.0.0.1/editor.html?id=flow&executionId=run-one',wait_until='networkidle')
  expect(p.locator('.er-dialog')).to_be_visible()
  expect(p.locator('.er-timeline li')).to_have_count(3)
  initial=p.evaluate('editor.getXML()')
  expect(p.locator('.er-current')).to_contain_text('1 / 3')
  p.locator('#er-next').click()
  expect(p.locator('.er-current')).to_contain_text('赋值节点')
  expect(p.locator('.er-active-node')).to_have_count(1)
  p.locator('#er-next').click();expect(p.locator('.er-current')).to_contain_text('失败')
  expect(p.locator('.er-failed-node')).to_have_count(1)
  p.locator('#er-prev').click();expect(p.locator('#er-range')).to_have_value('1')
  p.locator('#er-jump').select_option('0');expect(p.locator('.er-current')).to_contain_text('1 / 3')
  p.locator('#er-start').click()
  expect(p.locator('.er-current')).to_contain_text('3 / 3',timeout=8000)
  expect(p.locator('#er-play')).to_have_text('播放')
  p.evaluate("document.getElementById('er-play').click();document.getElementById('er-play').click()")
  expect(p.locator('#er-play')).to_have_text('播放')
  p.locator('.er-preview summary').click()
  expect(p.locator('.er-preview pre')).to_contain_text('真实样本')
  p.get_by_role('button',name='关闭执行回放').click()
  expect(p.locator('.er-active-node')).to_have_count(0)
  self.assertEqual(initial,p.evaluate('editor.getXML()'))
  self.assertEqual(self.errors,[])
 def test_running_replay_appends_events_without_submitting_execution(self):
  p=self.page;count=[0]
  def progress(route):
   count[0]+=1
   done=count[0]>1
   return route.fulfill(json={'code':1,'data':{'state':'SUCCESS' if done else 'RUNNING','nodeTimings':EVENTS[:2] if done else EVENTS[:1],'outputCount':1 if done else 0,'preview':[]}})
  p.route('**/crawler/executions/run-one/progress',progress)
  p.goto('http://127.0.0.1/editor.html?id=flow&executionId=run-one',wait_until='networkidle')
  expect(p.locator('.er-timeline li')).to_have_count(1)
  p.locator('#er-play').click()
  expect(p.locator('.er-timeline li')).to_have_count(2,timeout=9000)
  expect(p.locator('.er-current')).to_contain_text('2 / 2',timeout=9000)
  expect(p.locator('#er-play')).to_have_text('播放')
  self.assertFalse(any(path in ['/crawler/run','/crawler/save','/crawler/editor/save'] for path in self.calls))
  self.assertEqual(self.errors,[])

 def test_wrong_flow_execution_is_not_previewed(self):
  p=self.page
  p.route('**/crawler/executions/run-other',lambda r:r.fulfill(json={'code':1,'data':{'id':'run-other','flowId':'other','status':'SUCCESS'}}))
  p.goto('http://127.0.0.1/editor.html?id=flow&executionId=run-other',wait_until='networkidle')
  expect(p.locator('.er-error')).to_contain_text('不属于当前流程')
  expect(p.locator('.er-timeline li')).to_have_count(0)
  self.assertFalse('/crawler/executions/run-other/progress' in self.calls)
  self.assertEqual(self.errors,[])

 def test_execution_only_link_resolves_owning_flow(self):
  p=self.page;p.goto('http://127.0.0.1/editor.html?executionId=run-one',wait_until='domcontentloaded')
  p.wait_for_url('**/editor.html?executionId=run-one&id=flow',wait_until='networkidle')
  expect(p.locator('.er-dialog')).to_be_visible()
  expect(p.locator('.er-timeline li')).to_have_count(3)
  self.assertEqual(self.errors,[])
 def test_imported_restore_keeps_original_id_and_base_revision(self):
  import json
  p=self.page;restored=XML.replace('"remote"','"historical"')
  p.add_init_script('if(self===top)sessionStorage.setItem("gf-import-restore",'+json.dumps(json.dumps({'xml':restored,'name':'正式流程','sourceId':'flow','baseXml':XML,'owner':json.dumps(['default','one'],ensure_ascii=False,separators=(',',':'))}))+');')
  p.goto('http://127.0.0.1/editor.html?id=flow&draft=restore',wait_until='networkidle')
  expect(p.locator('.gf-flow-node')).to_have_count(3)
  p.locator('.btn-save').click()
  expect(p.locator('#gf-editor-save-state')).to_have_text('已保存')
  self.assertEqual(self.saves[0]['id'],'flow')
  self.assertEqual(self.saves[0]['revision'],hashlib.sha256(XML.encode()).hexdigest())
  self.assertIn('historical',self.saves[0]['xml'])
  self.assertEqual(self.errors,[])
 def test_changed_login_cannot_save_prior_accounts_edit(self):
  p=self.page;p.goto('http://127.0.0.1/editor.html?id=flow',wait_until='networkidle')
  p.locator('input[name=flowName]').fill('仍留在旧页的草稿')
  self.user='two'
  p.locator('.btn-save').click()
  expect(p.locator('#gf-editor-save-state')).to_contain_text('保存失败')
  # The delayed dirty-state refresh must not erase the failed-save feedback.
  p.wait_for_timeout(120)
  expect(p.locator('#gf-editor-save-state')).to_contain_text('保存失败')
  self.assertEqual(self.saves,[])
  expect(p.locator('input[name=flowName]')).to_have_value('仍留在旧页的草稿')

 def test_import_from_different_account_is_not_loaded(self):
  import json
  p=self.page
  p.add_init_script('if(self===top)sessionStorage.setItem("gf-import-foreign",'+json.dumps(json.dumps({'xml':XML.replace('正式流程','不应读取的草稿'),'name':'不应读取的草稿','owner':'another-user'}))+');')
  p.goto('http://127.0.0.1/editor.html?id=flow&draft=foreign',wait_until='networkidle')
  expect(p.locator('input[name=flowName]')).to_have_value('正式流程')
  self.assertIsNone(p.evaluate('sessionStorage.getItem("gf-import-foreign")'))
  self.assertEqual(self.errors,[])

if __name__=='__main__':unittest.main()
