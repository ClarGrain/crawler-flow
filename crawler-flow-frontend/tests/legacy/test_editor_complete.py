"""No live services. Covers optimistic saves, local merging and non-destructive view groups."""
import os
import unittest
from pathlib import Path
from urllib.parse import urlsplit
from playwright.sync_api import sync_playwright,expect

STATIC=Path(__file__).resolve().parents[2]/'public'
class EditorCompleteTest(unittest.TestCase):
 def test_merge_groups_vertical_draft_and_safe_new_nodes(self):
  with sync_playwright() as pw:
   browser=pw.chromium.launch(executable_path=os.getenv('PLAYWRIGHT_EXECUTABLE_PATH'), channel=os.getenv('PLAYWRIGHT_CHANNEL'))
   try:
    page=browser.new_page(viewport={'width':1440,'height':960},reduced_motion='reduce')
    page.set_default_timeout(10000)
    errors=[];calls=[]
    page.on('pageerror',lambda e:errors.append(str(e)))
    def serve(r):
     path=urlsplit(r.request.url).path
     if path=='/auth/me':return r.fulfill(json={'username':'same-user','tenantId':'tenant','role':'editor'})
     if path=='/crawler/editor/save':
      calls.append(r.request.post_data_json)
      return r.fulfill(json={'code':1,'data':{'conflict':False,'id':'new-flow','revision':'rev'}})
     if path=='/crawler/editor/draft':
      if r.request.method=='POST':return r.fulfill(json={'code':1,'data':True})
      return r.fulfill(json={'code':1,'data':{}})
     if path=='/crawler/shapes':return r.fulfill(json=[{'name':n,'title':n,'image':'resources/orbit.svg'} for n in ['condition','pagination','regexExtract','attachment','workbook','channelNotify']])
     asset=STATIC/path.lstrip('/')
     if asset.is_file():return r.fulfill(path=asset)
     return r.fulfill(json=[])
    page.route('**/*',serve)
    page.goto('http://127.0.0.1/editor.html',wait_until='networkidle')
    expect(page.get_by_role('button',name='同步草稿',exact=True)).to_be_attached()
    outcome=page.evaluate("""()=>{
     const xml=(a,b)=>'<mxGraphModel><root><mxCell id="0"/><mxCell id="1" parent="0"/><mxCell id="2" value="'+a+'" parent="1"/><mxCell id="3" value="'+b+'" parent="1"/></root></mxGraphModel>';
     const clean=gfEditorMerge(xml('a','b'),xml('local','b'),xml('a','remote'));
     const conflict=gfEditorMerge(xml('a','b'),xml('local','b'),xml('other','b'));
     return [clean.xml,clean.conflicts,conflict.conflicts];
    }""")
    self.assertIn('local',outcome[0]);self.assertIn('remote',outcome[0]);self.assertEqual(outcome[1],[]);self.assertEqual(outcome[2],['2'])
    self.assertEqual(page.evaluate('''()=>{
      const xml=JSON.stringify({shape:'start',meta:{id:1,name:'a'}});
      const base='<mxGraphModel><root><mxCell id="0"><JsonProperty>'+xml+'</JsonProperty></mxCell></root></mxGraphModel>';
      return gfEditorMerge(base,base.replace('"a"','"local"'),base.replace('"a"','"remote"')).conflicts;
    }'''),['0'])
    page.locator('[name=flowName]').fill('协作新流程')
    page.locator('.btn-save').click()
    expect(page.locator('#gf-editor-save-state')).to_have_text('已保存')
    self.assertEqual(len(calls),1)
    self.assertEqual(calls[0]['name'],'协作新流程')
    page.evaluate("""()=>{
      const g=editor.graph,m=g.getModel();m.beginUpdate();
      try{for(let i=0;i<2;i++){const c=g.insertVertex(g.getDefaultParent(),null,'变量'+i,240+i*180,80,64,64,'variable');c.data=new JsonProperty({shape:'variable'});}}
      finally{m.endUpdate();}
      g.setSelectionCells(g.getChildVertices(g.getDefaultParent()).slice(1));
    }""")
    page.get_by_role('button',name='折叠分组',exact=True).click()
    page.locator('.cf-editor-dialog').get_by_role('textbox').fill('小组')
    page.locator('.cf-editor-dialog').get_by_role('button',name='确认').click()
    page.locator('.ec-group button').first.click()
    self.assertEqual(page.evaluate("Object.values(editor.getModel().cells).filter(c=>c.vertex&&!c.visible).length"),2)
    expect(page.locator('#gf-canvas-guide')).to_be_hidden()
    self.assertEqual(page.evaluate("editor.graph.getChildVertices(editor.graph.getDefaultParent()).every(c=>c.parent===editor.graph.getDefaultParent())"),True)
    page.locator('.ec-group button').first.click()
    page.get_by_role('button',name='纵向布局',exact=True).click()
    page.get_by_role('button',name='同步草稿',exact=True).click()
    page.locator('.ec-dialog footer button').first.click()
    self.assertEqual(errors,[])
   except BaseException:
    page.screenshot(path='target/editor-finish/error.png')
    raise
   finally:browser.close()

 def test_collaboration_save_prevents_leaving_while_request_pending(self):
  with sync_playwright() as pw:
   browser=pw.chromium.launch(executable_path=os.getenv('PLAYWRIGHT_EXECUTABLE_PATH'), channel=os.getenv('PLAYWRIGHT_CHANNEL'))
   try:
    page=browser.new_page(reduced_motion='reduce')
    held=[]
    def serve(route):
     path=urlsplit(route.request.url).path
     if path=='/auth/me':return route.fulfill(json={'role':'editor','username':'user'})
     if path=='/crawler/editor/save':held.append(route);return
     asset=STATIC/path.lstrip('/')
     if asset.is_file():return route.fulfill(path=asset)
     return route.fulfill(json=[])
    page.route('**/*',serve)
    page.goto('http://127.0.0.1/editor.html',wait_until='networkidle')
    page.locator('input[name=flowName]').fill('等待保存')
    with page.expect_request('**/crawler/editor/save'):
     page.locator('.btn-save').click()
    self.assertFalse(page.evaluate('gfEditorCanLeave()'))
    expect(page.locator('#gf-editor-save-state')).to_have_text('保存中…')
    self.assertEqual(len(held),1)
    held[0].fulfill(json={'code':1,'data':{'id':'saved','conflict':False,'revision':'ok'}})
    expect(page.locator('#gf-editor-save-state')).to_have_text('已保存')
    self.assertTrue(page.evaluate('gfEditorCanLeave()'))
   finally:browser.close()

 def test_dynamic_sample_is_explicit_and_has_no_credentials(self):
  with sync_playwright() as pw:
   browser=pw.chromium.launch(executable_path=os.getenv('PLAYWRIGHT_EXECUTABLE_PATH'), channel=os.getenv('PLAYWRIGHT_CHANNEL'))
   try:
    page=browser.new_page(reduced_motion='reduce')
    calls=[]
    def serve(route):
     path=urlsplit(route.request.url).path
     if path=='/auth/me':return route.fulfill(json={'role':'editor','username':'user'})
     if path=='/crawler/editor/render-preview':
      calls.append(route.request.post_data_json)
      return route.fulfill(json={'code':1,'data':{'highlightHtml':'<ul><li>one</li><li>two</li></ul>','status':200,'driver':'playwright'}})
     asset=STATIC/path.lstrip('/')
     if asset.is_file():return route.fulfill(path=asset)
     return route.fulfill(json=[])
    page.route('**/*',serve)
    page.goto('http://127.0.0.1/editor.html',wait_until='networkidle')
    self.assertEqual(calls,[])
    page.get_by_role('button',name='可视化选字段',exact=True).click()
    page.locator('#ew-source-url').fill('https://example.com/')
    page.get_by_role('button',name='JS 动态页面采样',exact=True).click()
    page.locator('.cf-editor-dialog').get_by_role('button',name='取消').click()
    self.assertEqual(calls,[])
    page.get_by_role('button',name='JS 动态页面采样',exact=True).click()
    page.locator('.cf-editor-dialog').get_by_role('button',name='确认').click()
    expect(page.locator('#ew-html')).to_have_value('<ul><li>one</li><li>two</li></ul>')
    self.assertEqual(calls,[{'url':'https://example.com/'}])
   finally:browser.close()

if __name__=='__main__':unittest.main()
