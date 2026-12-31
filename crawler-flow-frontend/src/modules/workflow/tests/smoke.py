import os
from playwright.sync_api import sync_playwright,expect
from urllib.parse import urlsplit,parse_qs
HOST='http://127.0.0.1:'+os.getenv('WF_TEST_PORT','18991')
posts=[]
with sync_playwright() as p:
 b=p.chromium.launch(executable_path=os.getenv('WF_CHROMIUM_EXECUTABLE'), args=['--no-sandbox'])
 page=b.new_page(viewport={'width':1440,'height':900})
 errors=[]
 page.on('pageerror',lambda e:errors.append(str(e)))
 def route(r):
  u=urlsplit(r.request.url);path=u.path
  if u.netloc!=urlsplit(HOST).netloc:return r.abort()
  if path=='/auth/me': return r.fulfill(json={'username':'fixture','role':'admin','authEnabled':True,'tenantId':'default','permissions':['edit','run','schedule','remove','export']})
  if path=='/crawler/list':return r.fulfill(json={'content':[{'id':'mock-flow','name':'测试爬虫','enabled':'0','cron':'0 0 * * * ?','executeCount':3}], 'totalElements':1})
  if path=='/crawler/workspace/labels':return r.fulfill(json={'code':1,'data':[{'id':'mock-flow','folder':'测试分组','tags':'演示','pinned':False}]})
  if path=='/crawler/workspace/favorites':return r.fulfill(json={'code':1,'data':[]})
  if path=='/crawler/run':
   posts.append((path,r.request.method,parse_qs(u.query),r.request.headers.get('x-crawler-csrf')))
   return r.fulfill(json={'code':1,'data':{'executionId':'fixture-execution'}})
  if path in ['/crawler/other','/crawler/shapes']:return r.fulfill(json=[])
  if path.startswith(('/crawler/','/auth/','/rest/','/api/','/ws/')):return r.fulfill(json=[])
  if r.request.method!='GET':return r.abort()
  return r.continue_()
 page.route('**/*',route)
 page.goto(HOST+'/app/workflow',wait_until='networkidle')
 expect(page.get_by_text('测试爬虫',exact=True)).to_be_visible(timeout=25000)
 page.get_by_role('button',name='运行',exact=True).click()
 expect(page.get_by_text('将正式运行',exact=False)).to_be_visible()
 page.get_by_role('button',name='取消',exact=True).click()
 assert not posts
 page.get_by_role('button',name='运行',exact=True).click()
 page.get_by_role('button',name='确认',exact=True).click()
 expect(page.get_by_text('查看本次运行结果',exact=True)).to_be_visible()
 assert posts==[('/crawler/run','POST',{'id':['mock-flow']},'1')],posts
 page.get_by_role('button',name='新建流程',exact=True).click()
 expect(page.get_by_role('button',name='检查流程结构')).to_be_enabled(timeout=25000)
 page.get_by_role('button',name='检查流程结构').click()
 expect(page.get_by_text('当前画布：',exact=False)).to_be_visible()
 frame=page.frame_locator('iframe[title="完整流程编辑器"]')
 frame.locator('[name=flowName]').fill('未保存测试')
 page.wait_for_function("document.querySelector('iframe').contentWindow.gfEditorWorkbench.isDirty()")
 dialog=[]
 page.on('dialog',lambda d:(dialog.append(d.message),d.dismiss()))
 page.get_by_role('button',name='返回爬虫列表').click()
 confirmation=page.get_by_role('dialog',name='离开流程编辑器')
 expect(confirmation).to_contain_text('尚未保存')
 confirmation.get_by_role('button',name='取消',exact=True).click()
 expect(confirmation).not_to_be_visible()
 assert '/app/editor' in page.url,page.url
 assert not dialog,dialog
 print('PASS: workflow list, run confirmation/cancel, POST CSRF, real editor mxGraph inspect, dirty navigation cancellation; pageerrors:',errors)
 b.close()
